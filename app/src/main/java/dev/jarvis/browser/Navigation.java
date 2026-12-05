package dev.jarvis.browser;

import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

final class Navigation {
    private static final Pattern SCHEME = Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.-]*:.*", Pattern.DOTALL);
    private static final Pattern DOMAIN = Pattern.compile("^(?:[a-zA-Z0-9-]+\\.)+[a-zA-Z]{2,}(?::[0-9]+)?(?:[/?#].*)?$");
    private static final Pattern IPV4 = Pattern.compile("^(?:[0-9]{1,3}\\.){3}[0-9]{1,3}$");

    private static final Set<String> BLOCKED_TLDS = new HashSet<>(Arrays.asList(
            "xxx", "porn", "sex", "adult", "sexy"
    ));

    private static final Set<String> BLOCKED_DOMAINS = new HashSet<>(Arrays.asList(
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
    ));

    private static final String[] BLOCKED_HOST_SUBSTRINGS = {
            "porn", "xxx", "xvideos", "xnxx", "xhamster", "redtube", "spankbang",
            "chaturbate", "stripchat", "bongacams", "livejasmin", "camsoda",
            "myfreecams", "onlyfans", "fansly", "rule34", "hentai", "brazzers",
            "bangbros", "erome", "youjizz", "motherless", "eporner", "redgifs",
            "tube8", "txxx", "missav", "javhd", "literotica", "imagefap",
            "phncdn", "xhcdn", "fapello", "noodlemagazine", "porntrex",
            "hqporner", "youporn", "slutload", "tnaflix", "empflix", "drtuber",
            "nsfw", "jerkmate", "sxyprn", "streamate", "flirt4free", "efukt"
    };

    private static final Set<String> BLOCKED_HOST_TOKENS = new HashSet<>(Arrays.asList(
            "youtube", "sex", "anal", "nude", "nudes", "naked", "milf", "boobs",
            "tits", "pussy", "cock", "dick", "blowjob", "handjob", "camgirl",
            "camgirls", "fetish", "bdsm", "erotica", "ecchi", "camwhores",
            "fap", "jizz", "cum", "adult", "escort", "escorts"
    ));

    private Navigation() {}

    static boolean isSearchQuery(String input) {
        return !input.isEmpty() && !DOMAIN.matcher(input).matches()
                && !SCHEME.matcher(input).matches() && !input.contains("://");
    }

    static String addressOrSearch(String raw) {
        String input = raw.trim();
        if (input.isEmpty()) return null;
        if (DOMAIN.matcher(input).matches() && !input.matches("(?s).*\\s.*")) return "https://" + input;
        if (SCHEME.matcher(input).matches() || input.contains("://")) return input;
        try {
            return "https://www.google.com/search?safe=active&gbv=1&q=" + URLEncoder.encode(input, "UTF-8");
        } catch (UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static boolean isGoogleRedirect(String address) {
        if (address == null || address.length() > 4096 || address.indexOf('\\') >= 0) return false;
        try {
            URI uri = new URI(address);
            return "https".equalsIgnoreCase(uri.getScheme())
                    && "www.google.com".equalsIgnoreCase(uri.getHost())
                    && uri.getPort() == -1
                    && uri.getRawUserInfo() == null
                    && "/url".equals(uri.getRawPath())
                    && uri.getRawQuery() != null;
        } catch (java.net.URISyntaxException e) {
            return false;
        }
    }

    static String resultDestination(String address) {
        if (address == null) return null;
        try {
            URI uri = new URI(address);
            if (!"https".equals(uri.getScheme()) || !"www.google.com".equals(uri.getHost())
                    || uri.getPort() != -1 || uri.getRawUserInfo() != null
                    || !"/url".equals(uri.getRawPath()) || uri.getRawQuery() == null) return address;
            String candidate = null;
            for (String parameter : uri.getRawQuery().split("&")) {
                if (parameter.startsWith("q=") || parameter.startsWith("url=")) {
                    String value = URLDecoder.decode(parameter.substring(parameter.indexOf('=') + 1), "UTF-8");
                    if (value.indexOf(':') >= 0) {
                        if (parameter.startsWith("url=")) return value;
                        if (candidate == null) candidate = value;
                    }
                }
            }
            if (candidate != null) return candidate;
        } catch (java.net.URISyntaxException | IllegalArgumentException | UnsupportedEncodingException ignored) { }
        return address;
    }

    static boolean isGoogleSearch(String address) {
        try {
            URI uri = new URI(address);
            return "www.google.com".equalsIgnoreCase(uri.getHost()) && "/search".equals(uri.getRawPath());
        } catch (java.net.URISyntaxException | NullPointerException e) {
            return false;
        }
    }

    static boolean isBlockedHost(String rawHost) {
        if (rawHost == null || rawHost.isEmpty()) return true;
        String host = rawHost.toLowerCase(Locale.ROOT);
        while (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
        if (host.isEmpty() || "localhost".equals(host) || host.endsWith(".localhost") || host.endsWith(".local")) {
            return true;
        }
        if (isPrivateOrLoopbackIp(host)) return true;

        String[] labels = host.split("\\.");
        if (labels.length > 0 && BLOCKED_TLDS.contains(labels[labels.length - 1])) return true;

        String suffix = host;
        while (true) {
            if (BLOCKED_DOMAINS.contains(suffix)) return true;
            int dot = suffix.indexOf('.');
            if (dot < 0) break;
            suffix = suffix.substring(dot + 1);
        }

        for (String substring : BLOCKED_HOST_SUBSTRINGS) {
            if (host.contains(substring)) return true;
        }
        for (String label : labels) {
            for (String token : label.split("[-_]")) {
                if (BLOCKED_HOST_TOKENS.contains(token)) return true;
            }
        }
        return false;
    }

    private static boolean isPrivateOrLoopbackIp(String host) {
        if (host.indexOf(':') >= 0) {
            String compact = host.toLowerCase(Locale.ROOT);
            return "::1".equals(compact) || compact.equals("0:0:0:0:0:0:0:1")
                    || compact.startsWith("fe80:") || compact.startsWith("fc") || compact.startsWith("fd");
        }
        if (!IPV4.matcher(host).matches()) return false;
        String[] parts = host.split("\\.");
        try {
            int a = Integer.parseInt(parts[0]);
            int b = Integer.parseInt(parts[1]);
            int c = Integer.parseInt(parts[2]);
            int d = Integer.parseInt(parts[3]);
            if (a > 255 || b > 255 || c > 255 || d > 255) return true;
            return a == 0 || a == 10 || a == 127
                    || (a == 169 && b == 254)
                    || (a == 172 && b >= 16 && b <= 31)
                    || (a == 192 && b == 168);
        } catch (NumberFormatException e) {
            return true;
        }
    }

    static boolean allows(String url) {
        if (url == null || url.length() > 4096 || url.indexOf('\\') >= 0) return false;
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if ((!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme))
                    || uri.getRawUserInfo() != null || host == null) return false;
            if (isBlockedHost(host)) return false;
            String normalizedPath = uri.normalize().getRawPath();
            if (("google.com".equalsIgnoreCase(host) || host.toLowerCase(Locale.ROOT).endsWith(".google.com"))
                    && ("/url".equals(normalizedPath) || "/url".equals(uri.getRawPath()))) {
                return false;
            }
            return true;
        } catch (java.net.URISyntaxException e) {
            return false;
        }
    }
}
