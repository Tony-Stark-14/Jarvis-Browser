package dev.jarvis.browser;

import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLDecoder;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

final class ExternalLinks {
    enum Verdict {
        ALLOW_WEB,
        GOOGLE_REDIRECT,
        ROUTE_APP_STORE,
        ROUTE_EXTERNAL_APP,
        INTENT_URI,
        BLOCK_WEB
    }

    private static final Pattern VALID_SCHEME = Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.-]*$");

    private static final Set<String> DANGEROUS_WEB_SCHEMES = new HashSet<>(Arrays.asList(
            "javascript", "vbscript", "data", "blob", "about", "jarvis",
            "file", "content", "resource", "chrome", "moz-extension",
            "view-source", "filesystem"
    ));

    private static final Set<String> BLOCKED_APP_SCHEMES = new HashSet<>(Arrays.asList(
            "youtube", "vnd.youtube", "vnd.youtube.launch", "youtubekids",
            "fb", "fbapi", "fbauth", "fbauth2", "fb-messenger", "fb-messenger-share",
            "messenger", "instagram", "reddit", "threads", "barcelona"
    ));

    private static final Set<String> BLOCKED_PACKAGES = new HashSet<>(Arrays.asList(
            "com.google.android.youtube",
            "com.google.android.apps.youtube.kids",
            "com.google.android.apps.youtube.music",
            "com.google.android.apps.youtube.creator",
            "com.facebook.katana",
            "com.facebook.lite",
            "com.facebook.orca",
            "com.facebook.mlite",
            "com.instagram.android",
            "com.instagram.lite",
            "com.instagram.barcelona",
            "com.reddit.frontpage"
    ));

    private ExternalLinks() {}

    static Verdict classify(String rawUrl) {
        if (rawUrl == null) return Verdict.BLOCK_WEB;
        String trimmed = rawUrl.trim();
        if (trimmed.isEmpty() || trimmed.length() > 8192 || trimmed.indexOf('\\') >= 0) {
            return Verdict.BLOCK_WEB;
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch <= 0x1F || ch == 0x7F) return Verdict.BLOCK_WEB;
        }
        if (Navigation.isGoogleRedirect(trimmed)) {
            return Verdict.GOOGLE_REDIRECT;
        }

        int colon = trimmed.indexOf(':');
        if (colon <= 0) return Verdict.BLOCK_WEB;
        String scheme = trimmed.substring(0, colon).toLowerCase(Locale.ROOT);
        if (!VALID_SCHEME.matcher(scheme).matches()) return Verdict.BLOCK_WEB;

        if ("http".equals(scheme) || "https".equals(scheme)) {
            if (!Navigation.allows(trimmed)) return Verdict.BLOCK_WEB;
            if (isPlayStoreWebUrl(trimmed)) {
                String targetPkg = queryParam(trimmed, "id");
                if (isBlockedPackage(targetPkg, null)) return Verdict.BLOCK_WEB;
                String nestedLink = queryParam(trimmed, "link");
                if (nestedLink != null && classify(nestedLink) == Verdict.BLOCK_WEB) {
                    return Verdict.BLOCK_WEB;
                }
                return Verdict.ROUTE_APP_STORE;
            }
            return Verdict.ALLOW_WEB;
        }

        if ("intent".equals(scheme)) {
            IntentUris.ParsedIntent parsed = IntentUris.parse(trimmed, null);
            return parsed.blocked ? Verdict.BLOCK_WEB : Verdict.INTENT_URI;
        }

        if (DANGEROUS_WEB_SCHEMES.contains(scheme)) {
            return Verdict.BLOCK_WEB;
        }
        if (BLOCKED_APP_SCHEMES.contains(scheme) || Navigation.isBlockedKeyword(scheme)) {
            return Verdict.BLOCK_WEB;
        }
        if ("market".equals(scheme)) {
            String pkg = queryParam(trimmed, "id");
            if (isBlockedPackage(pkg, null)) return Verdict.BLOCK_WEB;
        }
        if (hasBlockedAuthority(trimmed)) {
            return Verdict.BLOCK_WEB;
        }
        return Verdict.ROUTE_EXTERNAL_APP;
    }

    static boolean isPlayStoreWebUrl(String url) {
        if (url == null) return false;
        try {
            URI uri = URI.create(url.trim());
            String host = uri.getHost();
            if (host == null) return false;
            String lowerHost = host.toLowerCase(Locale.ROOT);
            String path = uri.getPath() == null ? "" : uri.getPath();
            if ("play.google.com".equals(lowerHost)) {
                return "/store".equals(path) || path.startsWith("/store/");
            }
            return "market.android.com".equals(lowerHost) || "play.app.goo.gl".equals(lowerHost);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    static String playStoreMarketUri(String webUrl) {
        if (webUrl == null) return null;
        try {
            URI uri = URI.create(webUrl.trim());
            String host = uri.getHost();
            if (host == null) return null;
            String lowerHost = host.toLowerCase(Locale.ROOT);
            if (!"play.google.com".equals(lowerHost) && !"market.android.com".equals(lowerHost)) {
                return null;
            }
            String path = uri.getPath() == null ? "" : uri.getPath();
            String query = uri.getRawQuery();
            if (path.startsWith("/store/apps/details") || path.startsWith("/details")) {
                return query != null && !query.isEmpty() ? "market://details?" + query : null;
            }
            if (path.startsWith("/store/search") || path.startsWith("/search")) {
                return query != null && !query.isEmpty() ? "market://search?" + query : null;
            }
            return null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    static boolean isBlockedPackage(String rawPackage, String selfPackage) {
        if (rawPackage == null) return false;
        String pkg = rawPackage.trim().toLowerCase(Locale.ROOT);
        if (pkg.isEmpty()) return false;
        if (BLOCKED_PACKAGES.contains(pkg) || Navigation.isBlockedKeyword(pkg)) {
            return true;
        }
        return selfPackage != null && pkg.equals(selfPackage.trim().toLowerCase(Locale.ROOT));
    }

    static boolean isSelfPackage(String rawPackage, String selfPackage) {
        if (rawPackage == null) return false;
        String pkg = rawPackage.trim().toLowerCase(Locale.ROOT);
        if (pkg.startsWith("dev.jarvis.browser")) return true;
        return selfPackage != null && pkg.equals(selfPackage.trim().toLowerCase(Locale.ROOT));
    }

    private static boolean hasBlockedAuthority(String uriText) {
        int schemeSep = uriText.indexOf("://");
        if (schemeSep < 0) return false;
        int start = schemeSep + 3;
        int end = uriText.length();
        for (int i = start; i < uriText.length(); i++) {
            char ch = uriText.charAt(i);
            if (ch == '/' || ch == '?' || ch == '#') {
                end = i;
                break;
            }
        }
        String authority = uriText.substring(start, end);
        if (authority.isEmpty()) return false;
        int at = authority.lastIndexOf('@');
        if (at >= 0) authority = authority.substring(at + 1);
        int port = authority.indexOf(':');
        if (port >= 0 && !authority.startsWith("[")) authority = authority.substring(0, port);
        String lower = authority.toLowerCase(Locale.ROOT);
        if (lower.contains(".")) {
            return Navigation.isBlockedHost(lower);
        }
        return Navigation.isBlockedKeyword(lower);
    }

    static String queryParam(String url, String key) {
        if (url == null || key == null) return null;
        int q = url.indexOf('?');
        if (q < 0) return null;
        int hash = url.indexOf('#', q + 1);
        String query = hash >= 0 ? url.substring(q + 1, hash) : url.substring(q + 1);
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            if (key.equals(pair.substring(0, eq))) {
                try {
                    return URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                } catch (IllegalArgumentException | UnsupportedEncodingException ignored) {
                    return pair.substring(eq + 1);
                }
            }
        }
        return null;
    }
}
