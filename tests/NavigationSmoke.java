package dev.jarvis.browser;

public final class NavigationSmoke {
    public static void main(String[] args) {
        String search = Navigation.addressOrSearch("android tips & tricks");
        require(search.equals("https://www.google.com/search?safe=active&gbv=1&q=android+tips+%26+tricks"));
        require(Navigation.allows(search));
        require(Navigation.isSearchQuery("android browser"));
        require(!Navigation.isSearchQuery("https://example.org"));
        require(!Navigation.isSearchQuery("example.org:443"));
        require(!Navigation.isSearchQuery("javascript:alert(1)"));
        require(Navigation.addressOrSearch("example.org:443/a").equals("https://example.org:443/a"));
        require(Navigation.addressOrSearch("  ") == null);
        require(Navigation.allows(Navigation.resultDestination(
                "https://www.google.com/url?q=https%3A%2F%2Fexample.org%2F")));
        require(Navigation.allows(Navigation.resultDestination(
                "https://www.google.com/url?esrc=s&q=&rct=j&sa=U&url=https%3A%2F%2Fdeveloper.mozilla.org%2Fen-US%2F&ved=2ah")));
        require(!Navigation.allows(Navigation.resultDestination(
                "https://www.google.com/url?url=https%3A%2F%2Fyoutube.com%2F")));
        require(Navigation.isGoogleRedirect(
                "https://www.google.com/url?sa=t&url=CAESXwTest&uoh=2"));
        require(!Navigation.allows(Navigation.resultDestination(
                "https://www.google.com/url?sa=t&url=CAESXwTest&uoh=2")));
        require(!Navigation.isGoogleRedirect("https://www.google.com/search?q=test"));
        require(Navigation.resultDestination(null) == null);
        require("chatgpt://connector/oauth_callback/o4P1Z".equals(Navigation.resolveLocation(
                "https://www.google.com/url?sa=t&url=CAESXwTest",
                "chatgpt://connector/oauth_callback/o4P1Z")));
        require("market://details?id=com.openai.chatgpt".equals(Navigation.resolveLocation(
                "https://www.google.com/url?sa=t&url=CAESXwTest",
                "market://details?id=com.openai.chatgpt")));
        require("intent://details?id=com.openai.chatgpt#Intent;scheme=market;end".equals(Navigation.resolveLocation(
                "https://www.google.com/url?sa=t&url=CAESXwTest",
                "intent://details?id=com.openai.chatgpt#Intent;scheme=market;end")));
        require("https://example.org/next/file.apk".equals(Navigation.resolveLocation(
                "https://example.org/releases/latest",
                "/next/file.apk")));
        for (String allowed : new String[]{
                "https://dhamma.org/", "https://www.dhamma.org/en/courses/search",
                "https://en.wikipedia.org/wiki/Vipassan%C4%81", "https://example.org/",
                "http://example.org/", "https://developer.mozilla.org/en-US/",
                "https://sussex.ac.uk/", "https://analytics.google.com/",
                "https://example.org/?tag[0]=a|b",
                "https://en.wikipedia.org/wiki/Vipassan\u0101?ref=app&q=hello world",
                "https://www.google.com/search?q=vipassana"}) {
            require(Navigation.allows(allowed));
        }
        require("example.org".equals(Navigation.hostOf("https://example.org/?tag[0]=a|b")));
        for (String blocked : new String[]{
                "https://youtube.com", "https://m.youtube.com/watch?v=1", "https://youtu.be/abc",
                "https://youtube.in/", "https://youtube.com.",
                "https://facebook.com", "https://m.facebook.com/", "https://fb.com/", "https://fb.watch/",
                "https://instagram.com", "https://www.instagram.com/explore/", "https://instagr.am/",
                "https://reddit.com", "https://old.reddit.com/r/android/", "https://redd.it/123",
                "https://pornhub.com", "https://www.xvideos.com/", "https://xnxx.com/",
                "https://xhamster.com", "https://redtube.com", "https://onlyfans.com/",
                "https://chaturbate.com/", "https://example.xxx/", "https://sex.com/",
                "https://free-porn-videos.example/", "https://xhamster42.com/",
                "https://www.google.com/url", "https://www.google.com/search/../url",
                "https://evil@www.google.com/search", "https://localhost/",
                "http://127.0.0.1:8080/", "http://192.168.1.1/", "javascript:alert(1)"}) {
            require(!Navigation.allows(blocked));
        }
        System.out.println("Search and navigation policy checks passed");
    }

    private static void require(boolean value) {
        if (!value) throw new AssertionError();
    }
}
