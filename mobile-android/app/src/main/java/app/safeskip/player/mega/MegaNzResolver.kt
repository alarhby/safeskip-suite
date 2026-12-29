package app.safeskip.player.mega

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

data class MegaParsedLink(
    val fileId: String,
    val aesKey: ByteArray,
    val nonce: ByteArray,
)

data class MegaResolvedFile(
    val originalUrl: String,
    val fileId: String,
    val fileName: String,
    val fileSize: Long,
    val cdnUrl: String,
    val aesKey: ByteArray,
    val nonce: ByteArray,
)

/**
 * Native MEGA.nz public file resolver & AES-128-CTR decryptor.
 * Supports modern (mega.nz/file/ID#KEY, mega.nz/embed/ID#KEY) and legacy (mega.nz/#!ID!KEY) links.
 * Enables on-the-fly HTTP 206 streaming, seeking, Chromecast casting, and parallel downloading
 * without waiting for the entire encrypted file to download first.
 */
object MegaNzResolver {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val modernRegex = Regex("""mega\.(?:co\.)?nz/(?:file|embed)/([a-zA-Z0-9_-]+)#([a-zA-Z0-9_-]+)""")
    private val legacyRegex = Regex("""mega\.(?:co\.)?nz/#!([a-zA-Z0-9_-]+)!([a-zA-Z0-9_-]+)""")

    fun isMegaFileUrl(url: String): Boolean =
        modernRegex.containsMatchIn(url) || legacyRegex.containsMatchIn(url)

    fun parseLink(url: String): MegaParsedLink? {
        val match = modernRegex.find(url) ?: legacyRegex.find(url) ?: return null
        val fileId = match.groupValues[1]
        val rawKeyStr = match.groupValues[2]

        val rawKey = runCatching { decodeBase64Url(rawKeyStr) }.getOrNull() ?: return null
        if (rawKey.size < 32) return null

        val aesKey = ByteArray(16) { i ->
            (rawKey[i].toInt() xor rawKey[i + 16].toInt()).toByte()
        }
        val nonce = rawKey.copyOfRange(16, 24)
        return MegaParsedLink(fileId = fileId, aesKey = aesKey, nonce = nonce)
    }

    fun resolve(url: String): MegaResolvedFile? {
        val parsed = parseLink(url) ?: return null
        return runCatching {
            val payload = JSONArray().put(
                JSONObject().apply {
                    put("a", "g")
                    put("g", 1)
                    put("p", parsed.fileId)
                }
            ).toString()

            val req = Request.Builder()
                .url("https://g.api.mega.co.nz/cs?id=0")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36")
                .build()

            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return null
                val body = res.body?.string().orEmpty().trim()
                if (!body.startsWith("[")) return null
                val arr = JSONArray(body)
                val first = arr.optJSONObject(0) ?: return null
                val cdnUrl = first.optString("g")
                val fileSize = first.optLong("s", -1L)
                val encryptedAt = first.optString("at")
                if (cdnUrl.isBlank() || fileSize <= 0L) return null

                val fileName = decryptAttributesFileName(encryptedAt, parsed.aesKey)
                    ?: "mega_${parsed.fileId}.mp4"

                MegaResolvedFile(
                    originalUrl = url,
                    fileId = parsed.fileId,
                    fileName = fileName,
                    fileSize = fileSize,
                    cdnUrl = cdnUrl,
                    aesKey = parsed.aesKey,
                    nonce = parsed.nonce,
                )
            }
        }.getOrNull()
    }

    fun createCtrCipher(aesKey: ByteArray, nonce: ByteArray, blockIndex: Long): Cipher {
        val iv = ByteArray(16)
        System.arraycopy(nonce, 0, iv, 0, 8)
        for (i in 0 until 8) {
            iv[15 - i] = ((blockIndex ushr (i * 8)) and 0xFFL).toByte()
        }
        return Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(aesKey, "AES"), IvParameterSpec(iv))
        }
    }

    private fun decryptAttributesFileName(encodedAt: String, aesKey: ByteArray): String? {
        if (encodedAt.isBlank()) return null
        return runCatching {
            val encBytes = decodeBase64Url(encodedAt)
            val cipher = Cipher.getInstance("AES/CBC/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(aesKey, "AES"), IvParameterSpec(ByteArray(16)))
            val decrypted = cipher.doFinal(encBytes)
            val text = String(decrypted, Charsets.UTF_8).trimEnd('\u0000')
            if (!text.startsWith("MEGA{")) return null
            val json = JSONObject(text.removePrefix("MEGA"))
            json.optString("n").takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun decodeBase64Url(input: String): ByteArray {
        val normalized = input.replace('-', '+').replace('_', '/')
        val padLen = (4 - (normalized.length % 4)) % 4
        return Base64.getDecoder().decode(normalized + "=".repeat(padLen))
    }
}
