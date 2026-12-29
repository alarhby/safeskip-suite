package app.safeskip.player.browser

import android.net.Uri

/**
 * Multi-layer Strict Ad, Floating-Overlay, Popunder & Explicit-Redirect Shield
 * engineered for movie/anime streaming sites (fushaar, anime4up, egybest, mycima, etc.).
 */
object AdBlockerShield {

    private val blockedDomainKeywords = listOf(
        // Major ad, popunder, push, and floating-ad networks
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
        "pushwelcome", "notifpush", "pushub.net", "tizer", "teaser", "adsco.re",
        "adserver", "adnetwork", "adservice", "adtrack", "bannerflow", "floatingad",
        "outstream", "interstitial", "prebid", "fluidplayer.com/vast",
        // Gambling / betting / adult / explicit redirect domains
        "1xbet", "bet365", "melbet", "mostbet", "linebet", "22bet", "betwinner",
        "stripchat", "chaturbate", "bongacams", "livejasmin", "cam4", "camsoda",
        "myfreecams", "flirt4free", "xhamster", "xvideos", "xnxx", "pornhub",
        "redtube", "youporn", "spankbang", "brazzers", "onlyfans", "adultfriendfinder",
        "jerkmate", "fapceo", "nutaku", "hentaiheroes", "camwhores", "sex", "porn", "xxx",
    )

    private val blockedUrlPatterns = listOf(
        "/popunder", "/pop.js", "/pops.js", "/adserver", "/adframe", "/adclick",
        "/vast.xml", "/vpaid", "/preroll", "/midroll", "/ima3.js", "/pagead/",
        "/show_ads", "/ads/banner", "/banners/ad", "/inpagepush", "/push-worker",
        "/ads.js", "/ad.js", "/advert", "/floating_ad", "/sticky_ad",
        "ad_type=video", "ad_tag=", "vast_url=", "pop_url=", "click_id=",
    )

    private val safeCrossOriginHosts = listOf(
        "google.com", "youtube.com", "youtu.be", "vimeo.com", "dailymotion.com",
        "drive.google.com", "dropbox.com", "mega.nz", "mega.co.nz", "github.com", "wikipedia.org",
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

    fun baseDomain(url: String): String {
        val host = runCatching { Uri.parse(url).host.orEmpty().lowercase() }.getOrDefault("")
        if (host.isBlank()) return ""
        val parts = host.split(".").filter { it.isNotBlank() }
        return if (parts.size >= 2) "${parts[parts.size - 2]}.${parts[parts.size - 1]}" else host
    }

    fun isSuspiciousCrossOriginRedirect(currentPageUrl: String, targetUrl: String): Boolean {
        if (isBlockedAdUrl(targetUrl)) return true
        val currentBase = baseDomain(currentPageUrl)
        val targetBase = baseDomain(targetUrl)
        if (currentBase.isBlank() || targetBase.isBlank()) return false
        if (currentBase == targetBase) return false

        if (currentBase == "google.com" || currentBase == "bing.com" || currentBase == "duckduckgo.com") {
            return false
        }

        val lowerTarget = targetUrl.lowercase()
        if (safeCrossOriginHosts.any { lowerTarget.contains(it) }) return false

        return true
    }

    /**
     * Aggressive Floating Ad, Sticky Banner, Fake "Skip Ad", Transparent Click-Jacking
     * and VAST Pre-Roll Annihilator injected into the page and enforced via MutationObserver.
     */
    const val STRICT_AD_SHIELD_JS = """
        (function() {
          if (window.__safeskipAdShieldV4) return;
          window.__safeskipAdShieldV4 = true;

          // 1. Neutralize popup APIs
          try { window.open = function() { return null; }; } catch (e) {}

          // 2. Cosmetic CSS hiding known ad overlays, sticky banners, VAST/IMA layers, and floating widgets
          try {
            var style = document.createElement('style');
            style.id = '__safeskip_ad_css';
            style.textContent = [
              '.ima-ad-container, .vast-blocker, .jw-flag-ads .jw-overlays, .vjs-ad-overlay,',
              '.fluid_ad_container, .fluid_skip_button, .vast_video_loading, .ad-overlay,',
              '[id*="google_ads"], [class*="adsbygoogle"], [id*="ad-overlay"], [class*="ad-overlay"],',
              '[id*="popunder"], [class*="popunder"], [class*="skip-ad"], [id*="skip-ad"],',
              '[class*="skip_ad"], [id*="skip_ad"], [class*="ad-banner"], [id*="ad-banner"],',
              '[class*="floating-ad"], [id*="floating-ad"], [class*="sticky-ad"], [id*="sticky-ad"],',
              '[class*="ad_float"], [id*="ad_float"], [class*="float-ad"], [id*="float-ad"],',
              '[class*="banner-ad"], [id*="banner-ad"], [class*="ads-container"], [id*="ads-container"],',
              '[class*="adv-"], [id*="adv-"], [class*="sponsor"], [data-ad], [data-ad-slot],',
              'iframe[src*="doubleclick"], iframe[src*="googlesyndication"], iframe[src*="adsterra"],',
              'iframe[src*="exoclick"], iframe[src*="popads"], iframe[src*="tsyndicate"],',
              'iframe[src*="hilltop"], iframe[src*="monetag"], iframe[src*="clickadu"],',
              'a[target="_blank"][style*="position: fixed"], a[target="_blank"][style*="z-index: 999"] {',
              '  display: none !important; visibility: hidden !important; opacity: 0 !important; pointer-events: none !important;',
              '}'
            ].join('\n');
            (document.head || document.documentElement).appendChild(style);
          } catch (e) {}

          function isNavOrHeader(el) {
            var tag = (el.tagName || '').toUpperCase();
            if (tag === 'HEADER' || tag === 'NAV' || tag === 'FOOTER') return true;
            var idCls = ((el.id || '') + ' ' + (typeof el.className === 'string' ? el.className : '')).toLowerCase();
            if (idCls.indexOf('header') !== -1 || idCls.indexOf('navbar') !== -1 || idCls.indexOf('menu') !== -1 || idCls.indexOf('topbar') !== -1) {
              return true;
            }
            return false;
          }

          function hasRealVideo(el) {
            if (!el) return false;
            var tag = (el.tagName || '').toUpperCase();
            if (tag === 'VIDEO' || tag === 'IFRAME') return true;
            if (el.querySelector && el.querySelector('video, iframe')) return true;
            return false;
          }

          function purgeFloatingAds() {
            try {
              if (document.body && document.body.onclick) {
                var s = String(document.body.onclick);
                if (s.indexOf('open') !== -1 || s.indexOf('http') !== -1) document.body.onclick = null;
              }
              if (document.onclick) {
                var d = String(document.onclick);
                if (d.indexOf('open') !== -1 || d.indexOf('http') !== -1) document.onclick = null;
              }

              var vw = window.innerWidth || 360;
              var vh = window.innerHeight || 720;

              var all = document.querySelectorAll('div, a, span, section, aside, button, img, ins');
              for (var i = 0; i < all.length; i++) {
                var el = all[i];
                if (!el || !el.parentNode) continue;
                if (isNavOrHeader(el)) continue;

                var tag = (el.tagName || '').toUpperCase();
                if (tag === 'INS') {
                  el.remove();
                  continue;
                }

                // Never delete the container that wraps the real video player
                if (hasRealVideo(el)) continue;

                var txt = (el.innerText || '').trim().toLowerCase();

                // A. Kill ANY floating element containing "Skip Ad" / "تخطي الإعلان" (even inside nested wrappers)
                if (txt.length > 0 && txt.length <= 32 && (
                    txt.indexOf('skip ad') !== -1 ||
                    txt.indexOf('تخطي الإعلان') !== -1 ||
                    txt.indexOf('تخطي الاعلان') !== -1 ||
                    txt === 'إعلان' || txt === 'اعلان' || txt === 'advertisement'
                )) {
                  var target = el;
                  var cur = el.parentElement;
                  for (var depth = 0; depth < 4 && cur && cur !== document.body; depth++) {
                    if (hasRealVideo(cur) || isNavOrHeader(cur)) break;
                    var pcs = window.getComputedStyle(cur);
                    if (pcs.position === 'fixed' || pcs.position === 'absolute') {
                      target = cur;
                    }
                    cur = cur.parentElement;
                  }
                  target.remove();
                  continue;
                }

                var cs = window.getComputedStyle(el);
                var pos = cs.position;
                if (pos !== 'fixed' && pos !== 'absolute' && pos !== 'sticky') continue;

                var rect = el.getBoundingClientRect();
                if (rect.width <= 0 || rect.height <= 0) continue;

                var z = parseInt(cs.zIndex, 10) || 0;
                var op = parseFloat(cs.opacity);
                var bg = cs.backgroundColor || '';
                var isTransparent = (op <= 0.08) || (bg === 'rgba(0, 0, 0, 0)' || bg === 'transparent');

                // B. Kill transparent click-jacking shields covering player/screen
                if (isTransparent && z >= 20 && rect.width >= 100 && rect.height >= 100 && txt.length === 0) {
                  if (tag === 'A' || el.onclick || z >= 99) {
                    el.remove();
                    continue;
                  }
                }

                // C. Kill ALL position:fixed floating ad widgets, sticky bottom/corner banners, and circular floating ads
                if (pos === 'fixed' && rect.top > 75) {
                  // High z-index floating overlay (not a top navigation bar)
                  if (z >= 99 || tag === 'A' || (el.querySelector && el.querySelector('a[target="_blank"], img[src*="ad"], [class*="close"]'))) {
                    el.remove();
                    continue;
                  }
                  // Circular / floating corner badge or bottom sticky ad bar
                  var borderRadius = parseFloat(cs.borderRadius) || 0;
                  if (borderRadius >= 30 && rect.width >= 60 && rect.height >= 60 && rect.width < vw * 0.85) {
                    el.remove();
                    continue;
                  }
                  if (rect.bottom >= vh - 12 && rect.height >= 45 && rect.height <= 180) {
                    el.remove();
                    continue;
                  }
                }

                // D. Kill absolute high-z-index ad overlays sitting over video players (e.g. close '×' + circular/banner ad)
                if (pos === 'absolute' && z >= 999 && rect.width >= 80 && rect.height >= 60) {
                  if (tag === 'A' || (el.querySelector && el.querySelector('a[target="_blank"]')) || txt.indexOf('×') !== -1 || txt.indexOf('✕') !== -1) {
                    el.remove();
                    continue;
                  }
                }
              }

              // E. Fast-forward & mute any in-player VAST ad video
              var adVideos = document.querySelectorAll('.ima-ad-container video, .vjs-ad-playing video, .jw-flag-ads video');
              adVideos.forEach(function(v) {
                try {
                  v.muted = true;
                  if (v.duration && isFinite(v.duration) && v.duration > 0) {
                    v.currentTime = v.duration;
                  }
                } catch (e) {}
              });
            } catch (e) {}
          }

          purgeFloatingAds();
          setInterval(purgeFloatingAds, 700);
          try {
            var mo = new MutationObserver(function() { purgeFloatingAds(); });
            mo.observe(document.documentElement, { childList: true, subtree: true });
          } catch (e) {}
        })();
    """
}
