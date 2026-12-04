package dev.jarvis.browser;

import java.net.URI;
import java.net.URLEncoder;
import java.net.URLDecoder;
import java.io.UnsupportedEncodingException;
import java.util.regex.Pattern;

final class Navigation {
    private static final Pattern SCHEME = Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.-]*:.*", Pattern.DOTALL);
    private static final Pattern DOMAIN = Pattern.compile("^(?:[a-zA-Z0-9-]+\\.)+[a-zA-Z]{2,}(?::[0-9]+)?(?:[/?#].*)?$");

    private Navigation() {}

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

    static String resultDestination(String address) {
        try {
            URI uri = new URI(address);
            if (!"https".equals(uri.getScheme()) || !"www.google.com".equals(uri.getHost())
                    || uri.getPort() != -1 || uri.getRawUserInfo() != null
                    || !"/url".equals(uri.getRawPath()) || uri.getRawQuery() == null) return address;
            for (String parameter : uri.getRawQuery().split("&")) {
                if (parameter.startsWith("q=") || parameter.startsWith("url=")) {
                    return URLDecoder.decode(parameter.substring(parameter.indexOf('=') + 1), "UTF-8");
                }
            }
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

    static boolean allows(String url) {
        if (url == null || url.length() > 4096 || url.indexOf('\\') >= 0) return false;
        try {
            URI uri = new URI(url);
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null
                    || (uri.getPort() != -1 && uri.getPort() != 443) || host == null) return false;
            if ("www.google.com".equalsIgnoreCase(host)) {
                return "/search".equals(uri.getRawPath());
            }
            return "example.org".equalsIgnoreCase(host) || "developer.mozilla.org".equalsIgnoreCase(host);
        } catch (java.net.URISyntaxException e) {
            return false;
        }
    }
}
