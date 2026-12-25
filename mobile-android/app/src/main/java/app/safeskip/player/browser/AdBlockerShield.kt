package app.safeskip.player.browser

import android.net.Uri

/**
 * Multi-layer Strict Ad, Popunder, Explicit-Redirect & Transparent-Overlay Shield
 * tailored for movie/anime streaming sites (e.g. fushaar, anime4up, egybest, mycima, etc.).
 */
object AdBlockerShield {

    // Extensive blocklist of ad networks, popunders, push-ads, VAST/VPAID, and explicit/adult redirect domains
    private val blockedDomainKeywords = listOf(
        // Major ad & popunder networks
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "pagead2.",
        "popads.net", "popcash.net", "propellerads.com", "exoclick.com", "exosrv.com",
        "adsterra.com", "highperformanceformat.com", "profitablegate", "profitabledisplay",
        "juicyads.com", "mgid.com", "taboola.com", "outbrain.com", "hilltopads.net",
        "onclickalgo.com", "onclkds.com", "acscdn.com", "adnxs.com", "rubiconproject.com",
        "criteo.com", "syndication.realsrv", "realsrv.com", "magsrv.com", "tsyndicate.com",
        "trafficstars.com", "trafficjunky.net", "trafficfactory.biz", "clickadu.com",
        "galaksion.com", "monetag.com", "alwingulla.com", "inpagepush", "pushame.com",
        "adcash.com", "bidgear.com", "adspyglass.com", "plugrush.com", "adnium.com",
        "admaven.com", "ad-maven.com", "richpush.co", "evadav.com", "rollerads.com",
        "kadam.net", "clickadilla.com", "twinrdengine.com", "revcontent.com", "vidoomy.com",
        "pubfuture.com", "a-ads.com", "adskeeper.com", "bidvertiser.com", "chitika.com",
        "infolinks.com", "media.net", "openx.net", "pubmatic.com", "smartadserver.com",
        "spotxchange.com", "teads.tv", "yldbt.com", "zemanta.com", "zergnet.com",
        "undertone.com", "gumgum.com", "sharethrough.com", "triplelift.com", "33across.com",
        "casalemedia.com", "indexww.com", "lijit.com", "sovrn.com", "turn.com",
        "adform.net", "adroll.com", "adsrvr.org", "amazon-adsystem.com", "scorecardresearch.com",
        "quantserve.com", "mc.yandex.ru", "histats.com", "statcounter.com",
        "betterbanners", "popmyads", "popunder", "clkrev.com", "clksite.com",
        "directrev.com", "ero-advertising", "exdynsrv.com", "mndsrv.com", "pemsrv.com",
        "shoukigaigoors", "wpadmngr.com", "dolohen.com", "glizauvo.net", "whugesto.net",
        "pushwelcome", "notifpush", "pushub.net", "tizer", "teaser",
        // Gambling / betting / adult / explicit redirect domains
        "1xbet", "bet365", "melbet", "mostbet", "linebet", "22bet", "betwinner",
        "stripchat", "chaturbate", "bongacams", "livejasmin", "cam4", "camsoda",
        "myfreecams", "flirt4free", "xhamster", "xvideos", "xnxx", "pornhub",
        "redtube", "youporn", "spankbang", "brazzers", "onlyfans", "adultfriendfinder",
        "jerkmate", "fapceo", "nutaku", "hentaiheroes", "camwhores", "sex", "porn", "xxx",
    )

    // URL path patterns strongly associated with ad scripts, VAST pre-rolls, and popunders
    private val blockedUrlPatterns = listOf(
        "/popunder", "/pop.js", "/pops.js", "/adserver", "/adframe", "/adclick",
        "/vast.xml", "/vpaid", "/preroll", "/midroll", "/ima3.js", "/pagead/",
        "/show_ads", "/ads/banner", "/banners/ad", "/inpagepush", "/push-worker",
        "ad_type=video", "ad_tag=", "vast_url=", "pop_url=", "click_id=",
    )

    // Known safe/legitimate hosts allowed for cross-origin navigation (search, video hosts, CDNs)
    private val safeCrossOriginHosts = listOf(
        "google.com", "youtube.com", "youtu.be", "vimeo.com", "dailymotion.com",
        "drive.google.com", "dropbox.com", "github.com", "wikipedia.org",
        "mp4upload.com", "doodstream.com", "dood.", "uqload.", "voe.sx",
        "streamruby.", "megamax.", "videa.hu", "vk.com", "ok.ru",
        "filemoon.", "streamwish.", "vidmoly.", "mixdrop.", "upstream.",
        "fembed.", "streamsb.", "vidstream.", "sibnet.ru", "sendvid.com",
    )

    fun isBlockedAdUrl(url: String): Boolean {
        val lower = url.lowercase()
        if (blockedDomainKeywords.any { lower.contains(it) }) return true
        if (blockedUrlPatterns.any { lower.contains(it) }) return true
        return false
    }

    /**
     * Extracts the registrable base domain (e.g. "sub.fushaar-tv.site" -> "fushaar-tv.site").
     */
    fun baseDomain(url: String): String {
        val host = runCatching { Uri.parse(url).host.orEmpty().lowercase() }.getOrDefault("")
        if (host.isBlank()) return ""
        val parts = host.split(".").filter { it.isNotBlank() }
        return if (parts.size >= 2) "${parts[parts.size - 2]}.${parts[parts.size - 1]}" else host
    }

    /**
     * Decides if a main-frame navigation triggered by clicking inside a page is an unwanted
     * third-party ad redirect hijack.
     */
    fun isSuspiciousCrossOriginRedirect(currentPageUrl: String, targetUrl: String): Boolean {
        if (isBlockedAdUrl(targetUrl)) return true
        val currentBase = baseDomain(currentPageUrl)
        val targetBase = baseDomain(targetUrl)
        if (currentBase.isBlank() || targetBase.isBlank()) return false
        if (currentBase == targetBase) return false

        // Allow navigating from search engines (e.g. Google results) to any non-ad website
        if (currentBase == "google.com" || currentBase == "bing.com" || currentBase == "duckduckgo.com") {
            return false
        }

        // Allow known legitimate streaming / video / utility hosts
        val lowerTarget = targetUrl.lowercase()
        if (safeCrossOriginHosts.any { lowerTarget.contains(it) }) return false

        // Otherwise, a click on a streaming page trying to jump to an unknown third-party domain is blocked!
        return true
    }

    /**
     * Injected into every page & continuously enforced via MutationObserver:
     * 1. Neutralizes window.open() popups & body/document click-hijack listeners.
     * 2. Injects cosmetic CSS hiding known ad containers, VAST/IMA overlays, and fake "Skip Ad" layers.
     * 3. Scans & removes transparent click-jacking overlays (opacity:0 / transparent fixed/absolute layers
     *    sitting over the video player) and fake "Skip Ad" floating circles.
     * 4. Fast-forwards & mutes in-player pre-roll ad videos.
     */
    const val STRICT_AD_SHIELD_JS = """
        (function() {
          if (window.__safeskipAdShieldV3) return;
          window.__safeskipAdShieldV3 = true;

          // 1. Neutralize popup & redirect APIs
          try {
            window.open = function() { return null; };
          } catch (e) {}

          // 2. Inject cosmetic CSS hiding ad overlays, VAST blockers, banners, and popups
          try {
            var style = document.createElement('style');
            style.id = '__safeskip_ad_css';
            style.textContent = [
              '.ima-ad-container, .vast-blocker, .jw-flag-ads .jw-overlays, .vjs-ad-overlay,',
              '[id*="google_ads"], [class*="adsbygoogle"], [id*="ad-overlay"], [class*="ad-overlay"],',
              '[id*="popunder"], [class*="popunder"], [class*="skip-ad"], [id*="skip-ad"],',
              '[class*="ad-banner"], [id*="ad-banner"], [class*="floating-ad"], [id*="floating-ad"],',
              'iframe[src*="doubleclick"], iframe[src*="googlesyndication"], iframe[src*="adsterra"],',
              'iframe[src*="exoclick"], iframe[src*="popads"], iframe[src*="tsyndicate"],',
              'a[target="_blank"][style*="position: fixed"], a[target="_blank"][style*="z-index: 999"] {',
              '  display: none !important; visibility: hidden !important; pointer-events: none !important;',
              '}'
            ].join('\n');
            (document.head || document.documentElement).appendChild(style);
          } catch (e) {}

          // 3. Remove transparent click-jacking overlays & fake "Skip Ad" covers over the player
          function purgeAdOverlays() {
            try {
              // Strip click-hijack onclick handlers on root elements
              if (document.body && document.body.onclick) {
                var s = String(document.body.onclick);
                if (s.indexOf('open') !== -1 || s.indexOf('http') !== -1) document.body.onclick = null;
              }
              if (document.onclick) {
                var d = String(document.onclick);
                if (d.indexOf('open') !== -1 || d.indexOf('http') !== -1) document.onclick = null;
              }

              var all = document.querySelectorAll('div, a, span, section, aside, button');
              for (var i = 0; i < all.length; i++) {
                var el = all[i];
                if (!el || !el.parentNode) continue;
                // Never remove anything containing the actual video player or iframe
                if (el.querySelector && el.querySelector('video, iframe')) continue;

                var txt = (el.innerText || '').trim().toLowerCase();
                // Remove fake "Skip Ad" / "تخطي الإعلان" floating buttons & their circular wrappers
                if (txt === 'skip ad' || txt === 'skip ad >' || txt === 'skip ads' || txt === 'تخطي الإعلان' || txt === 'تخطي الاعلان') {
                  var parent = el.parentElement;
                  el.remove();
                  if (parent && !parent.querySelector('video, iframe')) {
                    var pStyle = window.getComputedStyle(parent);
                    if (pStyle.position === 'fixed' || pStyle.position === 'absolute') {
                      parent.remove();
                    }
                  }
                  continue;
                }

                var cs = window.getComputedStyle(el);
                if (cs.position !== 'fixed' && cs.position !== 'absolute') continue;

                var rect = el.getBoundingClientRect();
                var z = parseInt(cs.zIndex, 10) || 0;
                var op = parseFloat(cs.opacity);
                var bg = cs.backgroundColor || '';
                var isTransparent = (op <= 0.08) || (bg === 'rgba(0, 0, 0, 0)' || bg === 'transparent');

                // Transparent click-jacking shield covering player or screen
                if (isTransparent && z >= 50 && rect.width >= 120 && rect.height >= 120 && txt.length === 0) {
                  if (el.tagName === 'A' || el.onclick || z >= 999) {
                    el.remove();
                    continue;
                  }
                }

                // Fullscreen / huge high-z-index ad link overlay
                if (el.tagName === 'A' && el.target === '_blank' && rect.width >= 150 && rect.height >= 100) {
                  el.remove();
                  continue;
                }
              }

              // Fast-forward in-player VAST ad videos if present
              var adContainers = document.querySelectorAll('.ima-ad-container video, .vjs-ad-playing video, .jw-flag-ads video');
              adContainers.forEach(function(v) {
                try {
                  v.muted = true;
                  if (v.duration && isFinite(v.duration) && v.duration > 0) {
                    v.currentTime = v.duration;
                  }
                } catch (e) {}
              });
            } catch (e) {}
          }

          purgeAdOverlays();
          setInterval(purgeAdOverlays, 900);
          try {
            var mo = new MutationObserver(function() { purgeAdOverlays(); });
            mo.observe(document.documentElement, { childList: true, subtree: true });
          } catch (e) {}
        })();
    """
}
