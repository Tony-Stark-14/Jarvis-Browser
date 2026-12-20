package dev.jarvis.browser;

public final class ExternalLinksSmoke {
    public static void main(String[] args) {
        // 1. Standard allowed & blocked web URLs
        require(ExternalLinks.classify("https://github.com/Tony-Stark-14/Jarvis-Browser/releases")
                == ExternalLinks.Verdict.ALLOW_WEB);
        require(ExternalLinks.classify("https://www.google.com/url?q=https%3A%2F%2Fexample.org")
                == ExternalLinks.Verdict.GOOGLE_REDIRECT);
        require(ExternalLinks.classify("https://www.youtube.com/watch?v=123")
                == ExternalLinks.Verdict.BLOCK_WEB);
        require(ExternalLinks.classify("https://pornhub.com/")
                == ExternalLinks.Verdict.BLOCK_WEB);

        // 2. Dangerous web schemes remain blocked
        for (String blocked : new String[]{
                "javascript:alert(1)",
                "vbscript:msgbox(1)",
                "file:///etc/passwd",
                "content://media/external/file/1",
                "data:text/html,<script>alert(1)</script>",
                "blob:https://example.org/123",
                "about:blank",
                "jarvis://settings",
                "resource://android/assets/filter/",
                "chrome://settings",
                "moz-extension://id/page.html"
        }) {
            require(ExternalLinks.classify(blocked) == ExternalLinks.Verdict.BLOCK_WEB);
        }

        // 3. Blocked social & adult app schemes remain blocked
        for (String blockedApp : new String[]{
                "youtube://watch?v=123",
                "vnd.youtube://123",
                "vnd.youtube.launch://123",
                "youtubekids://home",
                "fb://profile/123",
                "fb-messenger://user/123",
                "messenger://chat",
                "instagram://user?username=foo",
                "reddit://r/android",
                "threads://user",
                "onlyfans://model",
                "pornhub://video"
        }) {
            require(ExternalLinks.classify(blockedApp) == ExternalLinks.Verdict.BLOCK_WEB);
        }

        // 4. Play Store web URLs route to Play Store app (with market URI derivation)
        require(ExternalLinks.classify("https://play.google.com/store/apps/details?id=com.openai.chatgpt")
                == ExternalLinks.Verdict.ROUTE_APP_STORE);
        require(ExternalLinks.classify("https://play.google.com/store/apps")
                == ExternalLinks.Verdict.ROUTE_APP_STORE);
        require(ExternalLinks.classify("https://market.android.com/details?id=com.openai.chatgpt")
                == ExternalLinks.Verdict.ROUTE_APP_STORE);
        require(ExternalLinks.classify("https://play.app.goo.gl/?link=https://play.google.com/store/apps/details?id=com.openai.chatgpt")
                == ExternalLinks.Verdict.ROUTE_APP_STORE);
        require(ExternalLinks.classify("https://play.google.com/about")
                == ExternalLinks.Verdict.ALLOW_WEB);
        require("market://details?id=com.openai.chatgpt".equals(
                ExternalLinks.playStoreMarketUri("https://play.google.com/store/apps/details?id=com.openai.chatgpt")));
        // Blocked package inside Play Store web URL is blocked
        require(ExternalLinks.classify("https://play.google.com/store/apps/details?id=com.google.android.youtube")
                == ExternalLinks.Verdict.BLOCK_WEB);
        require(ExternalLinks.classify("market://details?id=com.instagram.android")
                == ExternalLinks.Verdict.BLOCK_WEB);

        // 5. Valid external app schemes route externally
        for (String external : new String[]{
                "chatgpt://connector/oauth_callback/o4P1Zabc",
                "market://details?id=com.openai.chatgpt",
                "mailto:user@example.org",
                "tel:+15551234567",
                "sms:+15551234567",
                "geo:37.7749,-122.4194",
                "notion://www.notion.so/page",
                "upi://pay?pa=test@bank"
        }) {
            require(ExternalLinks.classify(external) == ExternalLinks.Verdict.ROUTE_EXTERNAL_APP);
        }

        // 6. Intent URI parsing & hardening
        require(ExternalLinks.classify("intent://details?id=com.openai.chatgpt#Intent;scheme=market;package=com.android.vending;end")
                == ExternalLinks.Verdict.INTENT_URI);

        IntentUris.ParsedIntent playIntent = IntentUris.parse(
                "intent://details?id=com.openai.chatgpt#Intent;scheme=market;package=com.android.vending;S.browser_fallback_url=https%3A%2F%2Fplay.google.com%2Fstore%2Fapps%2Fdetails%3Fid%3Dcom.openai.chatgpt;end",
                "dev.jarvis.browser.preview3");
        require(!playIntent.blocked);
        require("market://details?id=com.openai.chatgpt".equals(playIntent.dataUri));
        require("com.android.vending".equals(playIntent.packageName));
        require("https://play.google.com/store/apps/details?id=com.openai.chatgpt".equals(playIntent.fallbackUrl));

        // Intent targeting blocked package or blocked fallback or dangerous scheme
        IntentUris.ParsedIntent ytPkg = IntentUris.parse(
                "intent://watch?v=123#Intent;scheme=https;package=com.google.android.youtube;end",
                "dev.jarvis.browser.preview3");
        require(ytPkg.blocked);

        IntentUris.ParsedIntent ytHost = IntentUris.parse(
                "intent://www.youtube.com/watch?v=123#Intent;scheme=https;end",
                "dev.jarvis.browser.preview3");
        require(ytHost.blocked);

        IntentUris.ParsedIntent xssFallback = IntentUris.parse(
                "intent://open#Intent;scheme=myapp;package=com.example.app;S.browser_fallback_url=javascript%3Aalert(1);end",
                "dev.jarvis.browser.preview3");
        require(!xssFallback.blocked);
        require(xssFallback.fallbackUrl == null);

        IntentUris.ParsedIntent selfTarget = IntentUris.parse(
                "intent://example.org/#Intent;scheme=https;package=dev.jarvis.browser.preview3;end",
                "dev.jarvis.browser.preview3");
        require(selfTarget.packageName == null);

        IntentUris.ParsedIntent badScheme = IntentUris.parse(
                "intent:///etc/passwd#Intent;scheme=file;end",
                "dev.jarvis.browser.preview3");
        require(badScheme.blocked);

        System.out.println("ExternalLinks checks passed");
    }

    private static void require(boolean value) {
        if (!value) throw new AssertionError("ExternalLinks assertion failed");
    }
}
