"use strict";

const BLOCKED_TLDS = new Set(["xxx", "porn", "sex", "adult", "sexy"]);

const BLOCKED_DOMAINS = new Set([
    // YouTube
    "youtube.com", "youtu.be", "youtube-nocookie.com", "youtube.googleapis.com",
    "youtubekids.com", "ytimg.com", "yt3.ggpht.com", "googlevideo.com", "y2u.be",
    // Facebook & Meta social
    "facebook.com", "fb.com", "fb.me", "fb.watch", "fbsbx.com", "fbcdn.net",
    "messenger.com", "threads.net", "threads.com",
    // Instagram
    "instagram.com", "instagr.am", "cdninstagram.com", "ig.me",
    // Reddit
    "reddit.com", "redd.it", "redditmedia.com", "redditstatic.com",
    // Adult / Porn domains & CDNs
    "pornhub.com", "pornhub.org", "pornhubpremium.com", "phncdn.com",
    "xvideos.com", "xvideos2.com", "xvideos3.com", "xvideos.es", "xvideos-cdn.com",
    "xnxx.com", "xnxx.tv", "xnxx2.com", "xnxx3.com", "xnxx-cdn.com",
    "xhamster.com", "xhamster.desi", "xhamster.one", "xhamster2.com",
    "xhamster19.com", "xhamsterlive.com", "xhaccess.com", "xhcdn.com", "xhcdn.org",
    "redtube.com", "redtube.net", "youporn.com", "tube8.com",
    "spankbang.com", "spankbang.party", "spankwire.com", "beeg.com",
    "brazzers.com", "bangbros.com", "realitykings.com", "naughtyamerica.com",
    "chaturbate.com", "stripchat.com", "stripchat.global", "bongacams.com",
    "cam4.com", "camsoda.com", "myfreecams.com", "livejasmin.com",
    "onlyfans.com", "fansly.com", "rule34.xxx", "e621.net",
    "nhentai.net", "nhentai.to", "hanime.tv", "hentaihaven.xxx",
    "eporner.com", "txxx.com", "hclips.com", "upornia.com",
    "motherless.com", "drtuber.com", "tnaflix.com", "empflix.com",
    "sunporno.com", "keezmovies.com", "extremetube.com", "slutload.com",
    "nuvid.com", "4tube.com", "fapello.com", "erome.com",
    "coomer.su", "coomer.party", "kemono.su", "kemono.party",
    "imagefap.com", "literotica.com", "hqporner.com", "fuq.com",
    "youjizz.com", "jizzbunker.com", "vporn.com", "gotporn.com",
    "thumbzilla.com", "porntrex.com", "daftsex.com", "ixxx.com",
    "pornmd.com", "porn.com", "sex.com", "xxx.com",
    "javhd.com", "missav.com", "missav.ai", "jable.tv",
    "noodlemagazine.com", "redgifs.com", "pornpics.com", "xporn.com",
    "ok.xxx", "vjav.com", "supjav.com", "avgle.com", "thisav.com",
    "javmost.com", "fapster.xxx", "efukt.com", "heavy-r.com", "kaotic.com",
    "cliphunter.com", "iceporn.com", "zbporn.com", "alohatube.com",
    "porn300.com", "porn00.org", "sexvid.xxx", "adultfriendfinder.com",
    "ashleymadison.com", "cams.com", "jerkmate.com", "imlive.com",
    "flirt4free.com", "streamate.com", "xcams.com", "sexuria.com",
    "pornhd.com", "sxyprn.com", "biqle.ru", "watchporn.to"
]);

const BLOCKED_HOST_SUBSTRINGS = [
    "porn", "xxx", "xvideos", "xnxx", "xhamster", "redtube", "spankbang",
    "chaturbate", "stripchat", "bongacams", "livejasmin", "camsoda",
    "myfreecams", "onlyfans", "fansly", "rule34", "hentai", "brazzers",
    "bangbros", "erome", "youjizz", "motherless", "eporner", "redgifs",
    "tube8", "txxx", "missav", "javhd", "literotica", "imagefap",
    "phncdn", "xhcdn", "fapello", "noodlemagazine", "porntrex",
    "hqporner", "youporn", "slutload", "tnaflix", "empflix", "drtuber",
    "nsfw", "jerkmate", "sxyprn", "streamate", "flirt4free", "efukt"
];

const BLOCKED_HOST_SUBSTRING_RE = new RegExp(BLOCKED_HOST_SUBSTRINGS.join("|"));

const BLOCKED_HOST_TOKENS = new Set([
    "youtube", "sex", "anal", "nude", "nudes", "naked", "milf", "boobs",
    "tits", "pussy", "cock", "dick", "blowjob", "handjob", "camgirl",
    "camgirls", "fetish", "bdsm", "erotica", "ecchi", "camwhores",
    "fap", "jizz", "cum", "adult", "escort", "escorts"
]);

const MAX_HOST_CACHE = 512;
const ALLOWED_HOST_CACHE = new Set();
const BLOCKED_HOST_CACHE = new Set();

function cacheHost(host, blocked) {
    const cache = blocked ? BLOCKED_HOST_CACHE : ALLOWED_HOST_CACHE;
    if (cache.size >= MAX_HOST_CACHE) cache.clear();
    cache.add(host);
    return blocked;
}

function isPrivateOrLoopbackIp(host) {
    if (host.includes(":")) {
        return host === "::1" || host === "0:0:0:0:0:0:0:1"
            || host.startsWith("fe80:") || host.startsWith("fc") || host.startsWith("fd");
    }
    if (!/^(?:\d{1,3}\.){3}\d{1,3}$/.test(host)) return false;
    const parts = host.split(".").map(Number);
    if (parts.some(p => p > 255)) return true;
    const [a, b] = parts;
    return a === 0 || a === 10 || a === 127
        || (a === 169 && b === 254)
        || (a === 172 && b >= 16 && b <= 31)
        || (a === 192 && b === 168);
}

function isBlockedHost(rawHost) {
    let host = (rawHost || "").toLowerCase().replace(/\.+$/, "");
    if (host.startsWith("[") && host.endsWith("]")) host = host.slice(1, -1);
    if (!host || host === "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) {
        return true;
    }
    if (BLOCKED_HOST_CACHE.has(host)) return true;
    if (ALLOWED_HOST_CACHE.has(host)) return false;
    if (isPrivateOrLoopbackIp(host)) return cacheHost(host, true);

    const labels = host.split(".");
    if (labels.length > 0 && BLOCKED_TLDS.has(labels[labels.length - 1])) {
        return cacheHost(host, true);
    }

    let suffix = host;
    while (suffix) {
        if (BLOCKED_DOMAINS.has(suffix)) return cacheHost(host, true);
        const dot = suffix.indexOf(".");
        if (dot < 0) break;
        suffix = suffix.slice(dot + 1);
    }

    if (BLOCKED_HOST_SUBSTRING_RE.test(host)) return cacheHost(host, true);

    for (const label of labels) {
        for (const token of label.split(/[-_]/)) {
            if (BLOCKED_HOST_TOKENS.has(token)) return cacheHost(host, true);
        }
    }
    return cacheHost(host, false);
}

function isAllowedHttpUrl(target) {
    const schemeOk = target.protocol === "https:" || target.protocol === "http:"
        || target.protocol === "wss:" || target.protocol === "ws:";
    if (!schemeOk || target.username || target.password || isBlockedHost(target.hostname)) {
        return false;
    }
    if ((target.hostname === "google.com" || target.hostname.endsWith(".google.com"))
            && target.pathname === "/url") {
        return false;
    }
    return true;
}

browser.webRequest.onBeforeRequest.addListener(request => {
    try {
        if (!request || typeof request.url !== "string" || request.url.includes("\\")) {
            return { cancel: true };
        }
        const target = new URL(request.url);
        if (target.protocol === "blob:") {
            const inner = new URL(request.url.slice(5));
            const innerSchemeOk = inner.protocol === "https:" || inner.protocol === "http:";
            if (!innerSchemeOk || !isAllowedHttpUrl(inner)) {
                return { cancel: true };
            }
            return { cancel: false };
        }
        return { cancel: !isAllowedHttpUrl(target) };
    } catch {
        return { cancel: true };
    }
}, { urls: ["<all_urls>"] }, ["blocking"]);

let activePort = null;
function connect() {
    let acked = false;
    const port = browser.runtime.connectNative("jarvisPolicy");
    activePort = port;
    let timer = null;
    if (port.onMessage) {
        port.onMessage.addListener(msg => {
            if (msg && msg.type === "ack") {
                acked = true;
                if (timer !== null && typeof clearTimeout === "function") {
                    clearTimeout(timer);
                    timer = null;
                }
            }
        });
        timer = setTimeout(() => {
            if (!acked && activePort === port) {
                try { if (port.disconnect) port.disconnect(); } catch {}
                connect();
            }
        }, 250);
    }
    port.onDisconnect.addListener(() => {
        if (timer !== null && typeof clearTimeout === "function") {
            clearTimeout(timer);
            timer = null;
        }
        if (activePort === port) setTimeout(connect, 250);
    });
    port.postMessage({ type: "ready", policy: 2 });
}
connect();
