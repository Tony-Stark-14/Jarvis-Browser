package dev.jarvis.browser;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.util.Locale;
import java.util.regex.Pattern;

final class IntentUris {
    private static final Pattern SAFE_SCHEME = Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.-]*$");

    static final class ParsedIntent {
        final boolean blocked;
        final String dataUri;
        final String action;
        final String packageName;
        final String fallbackUrl;

        ParsedIntent(
                boolean blocked,
                String dataUri,
                String action,
                String packageName,
                String fallbackUrl
        ) {
            this.blocked = blocked;
            this.dataUri = dataUri;
            this.action = action;
            this.packageName = packageName;
            this.fallbackUrl = fallbackUrl;
        }
    }

    private IntentUris() {}

    static ParsedIntent parse(String rawUri, String selfPackage) {
        if (rawUri == null) return blocked();
        String trimmed = rawUri.trim();
        if (trimmed.length() > 8192 || !trimmed.regionMatches(true, 0, "intent:", 0, 7)) {
            return blocked();
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch <= 0x1F || ch == 0x7F) return blocked();
        }

        int marker = trimmed.indexOf("#Intent;");
        String body = marker >= 0 ? trimmed.substring(7, marker) : trimmed.substring(7);
        String fragment = marker >= 0 ? trimmed.substring(marker + 8) : "";

        String scheme = null;
        String packageName = null;
        String action = null;
        String fallbackUrl = null;

        if (!fragment.isEmpty()) {
            for (String token : fragment.split(";")) {
                if (token.isEmpty() || "end".equals(token) || "SEL".equals(token)) continue;
                int eq = token.indexOf('=');
                if (eq <= 0) continue;
                String key = token.substring(0, eq);
                String val = decode(token.substring(eq + 1));
                if ("scheme".equals(key)) {
                    scheme = val == null ? null : val.trim().toLowerCase(Locale.ROOT);
                } else if ("package".equals(key)) {
                    packageName = val == null ? null : val.trim();
                } else if ("action".equals(key)) {
                    action = val == null ? null : val.trim();
                } else if ("S.browser_fallback_url".equals(key)) {
                    if (val != null && Navigation.allows(val.trim())) {
                        fallbackUrl = val.trim();
                    }
                }
                // Deliberately ignore component= and SEL so callers cannot target non-exported activities.
            }
        }

        if (scheme == null || scheme.isEmpty()) {
            if (body.startsWith("//") && body.length() > 2) {
                scheme = "https";
            } else {
                return blocked();
            }
        }
        if (!SAFE_SCHEME.matcher(scheme).matches()) {
            return blocked();
        }

        String dataUri = scheme + ":" + body;
        if (ExternalLinks.classify(dataUri) == ExternalLinks.Verdict.BLOCK_WEB) {
            return blocked();
        }
        if (packageName != null && !packageName.isEmpty()) {
            if (ExternalLinks.isSelfPackage(packageName, selfPackage)) {
                packageName = null;
            } else if (ExternalLinks.isBlockedPackage(packageName, null)) {
                return blocked();
            }
        } else {
            packageName = null;
        }
        if (action != null && action.isEmpty()) action = null;
        return new ParsedIntent(false, dataUri, action, packageName, fallbackUrl);
    }

    private static ParsedIntent blocked() {
        return new ParsedIntent(true, null, null, null, null);
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value, "UTF-8");
        } catch (IllegalArgumentException | UnsupportedEncodingException ignored) {
            return null;
        }
    }
}
