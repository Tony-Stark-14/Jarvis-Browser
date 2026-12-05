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
        for (String blocked : new String[]{"https://youtube.com", "https://reddit.com", "https://www.google.com/url",
                "https://www.google.com/search/../url", "https://www.google.com.evil.example/search",
                "https://evil@www.google.com/search", "http://www.google.com/search"}) {
            require(!Navigation.allows(blocked));
        }
        System.out.println("Search and navigation policy checks passed");
    }

    private static void require(boolean value) {
        if (!value) throw new AssertionError();
    }
}
