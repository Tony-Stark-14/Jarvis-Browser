package dev.jarvis.browser;

import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

final class Navigation {
    private static final Pattern SCHEME = Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.-]*:.*", Pattern.DOTALL);
    private static final Pattern DOMAIN = Pattern.compile("^(?:[a-zA-Z0-9-]+\\.)+[a-zA-Z]{2,}(?::[0-9]+)?(?:[/?#].*)?$");
    private static final Pattern IPV4 = Pattern.compile("^(?:[0-9]{1,3}\\.){3}[0-9]{1,3}$");

    private static final class ParsedUrl {
        final String scheme;
        final String host;
        final int port;
        final String rawPath;
        final String normalizedPath;
        final String rawQuery;

        ParsedUrl(String scheme, String host, int port, String rawPath, String normalizedPath, String rawQuery) {
            this.scheme = scheme;
            this.host = host;
            this.port = port;
            this.rawPath = rawPath;
            this.normalizedPath = normalizedPath;
            this.rawQuery = rawQuery;
        }
    }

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

    private static ParsedUrl parseWebUrl(String url) {
        if (url == null) return null;
        String trimmed = url.trim();
        if (trimmed.isEmpty() || trimmed.length() > 8192 || trimmed.indexOf('\\') >= 0) return null;
        int schemeEnd = trimmed.indexOf("://");
        if (schemeEnd <= 0) return null;
        String scheme = trimmed.substring(0, schemeEnd).toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme) && !"http".equals(scheme)) return null;

        int authStart = schemeEnd + 3;
        int restStart = trimmed.length();
        for (int i = authStart; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch <= 0x1F || ch == 0x7F) return null;
            if (ch == '/' || ch == '?' || ch == '#') {
                restStart = i;
                break;
            }
        }
        String authority = trimmed.substring(authStart, restStart);
        if (authority.isEmpty() || authority.indexOf('@') >= 0) return null;
        for (int i = 0; i < authority.length(); i++) {
            if (Character.isWhitespace(authority.charAt(i))) return null;
        }

        String host;
        int port = -1;
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            if (close <= 1) return null;
            host = authority.substring(1, close);
            if (close + 1 < authority.length()) {
                if (authority.charAt(close + 1) != ':') return null;
                port = parsePort(authority.substring(close + 2));
                if (port <= 0) return null;
            }
        } else {
            int colon = authority.indexOf(':');
            if (colon >= 0) {
                if (authority.indexOf(':', colon + 1) >= 0) return null;
                host = authority.substring(0, colon);
                port = parsePort(authority.substring(colon + 1));
                if (port <= 0) return null;
            } else {
                host = authority;
            }
            if (host.indexOf('[') >= 0 || host.indexOf(']') >= 0) return null;
        }
        if (host.isEmpty()) return null;

        String rest = trimmed.substring(restStart);
        int hash = rest.indexOf('#');
        String beforeHash = hash >= 0 ? rest.substring(0, hash) : rest;
        int queryPos = beforeHash.indexOf('?');
        String rawPath = queryPos >= 0 ? beforeHash.substring(0, queryPos) : beforeHash;
        String rawQuery = queryPos >= 0 ? beforeHash.substring(queryPos + 1) : null;
        for (int i = 0; i < beforeHash.length(); i++) {
            char ch = beforeHash.charAt(i);
            if (ch <= 0x1F || ch == 0x7F) return null;
        }
        if (rawPath.isEmpty()) rawPath = "/";
        return new ParsedUrl(scheme, host, port, rawPath, normalizePath(rawPath), rawQuery);
    }

    private static int parsePort(String raw) {
        if (raw.isEmpty() || raw.length() > 5) return -1;
        for (int i = 0; i < raw.length(); i++) {
            if (raw.charAt(i) < '0' || raw.charAt(i) > '9') return -1;
        }
        int port = Integer.parseInt(raw);
        return port >= 1 && port <= 65535 ? port : -1;
    }

    private static String normalizePath(String path) {
        Deque<String> segments = new ArrayDeque<>();
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || ".".equals(part)) continue;
            if ("..".equals(part)) {
                if (!segments.isEmpty()) segments.removeLast();
            } else {
                segments.addLast(part);
            }
        }
        if (segments.isEmpty()) return "/";
        StringBuilder out = new StringBuilder();
        for (String seg : segments) out.append('/').append(seg);
        return out.toString();
    }

    static boolean isGoogleRedirect(String address) {
        ParsedUrl uri = parseWebUrl(address);
        return uri != null
                && "https".equals(uri.scheme)
                && "www.google.com".equalsIgnoreCase(uri.host)
                && uri.port == -1
                && "/url".equals(uri.normalizedPath)
                && uri.rawQuery != null;
    }

    static String resultDestination(String address) {
        if (address == null) return null;
        String trimmed = address.trim();
        ParsedUrl uri = parseWebUrl(trimmed);
        if (uri == null || !"https".equals(uri.scheme) || !"www.google.com".equalsIgnoreCase(uri.host)
                || uri.port != -1 || !"/url".equals(uri.normalizedPath) || uri.rawQuery == null) {
            return trimmed;
        }
        try {
            String candidate = null;
            for (String parameter : uri.rawQuery.split("&")) {
                if (parameter.startsWith("q=") || parameter.startsWith("url=")) {
                    String value = URLDecoder.decode(parameter.substring(parameter.indexOf('=') + 1), "UTF-8");
                    if (value.indexOf(':') >= 0) {
                        if (parameter.startsWith("url=")) return value;
                        if (candidate == null) candidate = value;
                    }
                }
            }
            if (candidate != null) return candidate;
        } catch (IllegalArgumentException | UnsupportedEncodingException ignored) { }
        return trimmed;
    }

    static boolean isGoogleSearch(String address) {
        ParsedUrl uri = parseWebUrl(address);
        return uri != null && "www.google.com".equalsIgnoreCase(uri.host) && "/search".equals(uri.normalizedPath);
    }

    static String resolveLocation(String baseUrl, String location) {
        if (location == null) return null;
        String trimmed = location.trim();
        if (trimmed.isEmpty()) return null;
        if (SCHEME.matcher(trimmed).matches() || trimmed.contains("://")) {
            return trimmed;
        }
        if (baseUrl == null || baseUrl.trim().isEmpty()) return null;
        try {
            return URI.create(baseUrl.trim()).resolve(trimmed).toString();
        } catch (IllegalArgumentException ignored) {
            try {
                return new URL(new URL(baseUrl.trim()), trimmed).toString();
            } catch (java.net.MalformedURLException ignored2) {
                return null;
            }
        }
    }

    static boolean isBlockedKeyword(String rawValue) {
        if (rawValue == null || rawValue.isEmpty()) return false;
        String lower = rawValue.toLowerCase(Locale.ROOT);
        for (String substring : BLOCKED_HOST_SUBSTRINGS) {
            if (lower.contains(substring)) return true;
        }
        for (String segment : lower.split("[./:_-]+")) {
            if (BLOCKED_HOST_TOKENS.contains(segment)) return true;
        }
        return false;
    }

    static String hostOf(String address) {
        ParsedUrl uri = parseWebUrl(address);
        return uri == null ? null : uri.host;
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
        ParsedUrl uri = parseWebUrl(url);
        if (uri == null || isBlockedHost(uri.host)) return false;
        String lowerHost = uri.host.toLowerCase(Locale.ROOT);
        while (lowerHost.endsWith(".")) lowerHost = lowerHost.substring(0, lowerHost.length() - 1);
        if (("google.com".equals(lowerHost) || lowerHost.endsWith(".google.com"))
                && ("/url".equals(uri.normalizedPath) || "/url".equals(uri.rawPath))) {
            return false;
        }
        return true;
    }
}
