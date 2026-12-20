package dev.jarvis.browser;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import java.util.List;

final class AppLauncher {
    enum Status {
        LAUNCHED,
        FALLBACK_WEB,
        BLOCKED,
        NO_APP
    }

    static final class Result {
        final Status status;
        final String fallbackWebUrl;

        private Result(Status status, String fallbackWebUrl) {
            this.status = status;
            this.fallbackWebUrl = fallbackWebUrl;
        }

        static Result launched() { return new Result(Status.LAUNCHED, null); }
        static Result fallbackWeb(String url) { return new Result(Status.FALLBACK_WEB, url); }
        static Result blocked() { return new Result(Status.BLOCKED, null); }
        static Result noApp() { return new Result(Status.NO_APP, null); }
    }

    private AppLauncher() {}

    static boolean canOpenInApp(Context context, String url) {
        if (context == null || url == null) return false;
        ExternalLinks.Verdict verdict = ExternalLinks.classify(url);
        if (verdict == ExternalLinks.Verdict.BLOCK_WEB || verdict == ExternalLinks.Verdict.GOOGLE_REDIRECT) {
            return false;
        }
        if (verdict == ExternalLinks.Verdict.INTENT_URI) {
            IntentUris.ParsedIntent parsed = IntentUris.parse(url, context.getPackageName());
            if (parsed.blocked) return false;
            Intent intent = buildHardenedIntent(parsed);
            return hasHandler(context, intent);
        }
        if (verdict == ExternalLinks.Verdict.ROUTE_EXTERNAL_APP || verdict == ExternalLinks.Verdict.ROUTE_APP_STORE) {
            Intent intent = buildViewIntent(url, true);
            if (hasHandler(context, intent)) return true;
            if (verdict == ExternalLinks.Verdict.ROUTE_APP_STORE) {
                String market = ExternalLinks.playStoreMarketUri(url);
                if (market != null) return hasHandler(context, buildViewIntent(market, true));
            }
            return false;
        }
        // ALLOW_WEB: only advertise "Open in app" if a non-browser app specifically handles this URL.
        Intent intent = buildViewIntent(url, true);
        return hasNonBrowserHandler(context, intent);
    }

    static Result launch(Context context, String rawUrl) {
        if (context == null || rawUrl == null) return Result.blocked();
        ExternalLinks.Verdict verdict = ExternalLinks.classify(rawUrl);
        if (verdict == ExternalLinks.Verdict.BLOCK_WEB) return Result.blocked();
        if (verdict == ExternalLinks.Verdict.ALLOW_WEB || verdict == ExternalLinks.Verdict.GOOGLE_REDIRECT) {
            return Result.fallbackWeb(rawUrl);
        }

        if (verdict == ExternalLinks.Verdict.ROUTE_APP_STORE) {
            if (tryStart(context, buildViewIntent(rawUrl, true))) {
                return Result.launched();
            }
            String marketUri = ExternalLinks.playStoreMarketUri(rawUrl);
            if (marketUri != null && tryStart(context, buildViewIntent(marketUri, true))) {
                return Result.launched();
            }
            return Result.fallbackWeb(rawUrl);
        }

        if (verdict == ExternalLinks.Verdict.ROUTE_EXTERNAL_APP) {
            if (tryStart(context, buildViewIntent(rawUrl, true))) {
                return Result.launched();
            }
            // Fallback for custom schemes where the target Activity omitted CATEGORY_BROWSABLE
            // or matched outside strict non-browser flag, while still ensuring we never target Jarvis itself.
            Intent relaxed = buildViewIntent(rawUrl, false);
            if (hasNonSelfHandler(context, relaxed) && tryStart(context, relaxed)) {
                return Result.launched();
            }
            return Result.noApp();
        }

        // INTENT_URI
        IntentUris.ParsedIntent parsed = IntentUris.parse(rawUrl, context.getPackageName());
        if (parsed.blocked) return Result.blocked();

        Intent intent = buildHardenedIntent(parsed);
        if (tryStart(context, intent)) {
            return Result.launched();
        }
        if (parsed.fallbackUrl != null) {
            return Result.fallbackWeb(parsed.fallbackUrl);
        }
        if (parsed.packageName != null && !"com.android.vending".equalsIgnoreCase(parsed.packageName)) {
            String marketPkg = "market://details?id=" + Uri.encode(parsed.packageName);
            if (tryStart(context, buildViewIntent(marketPkg, true))) {
                return Result.launched();
            }
            String webPlay = "https://play.google.com/store/apps/details?id=" + Uri.encode(parsed.packageName);
            if (Navigation.allows(webPlay)) {
                return Result.fallbackWeb(webPlay);
            }
        }
        return Result.noApp();
    }

    private static Intent buildViewIntent(String uriText, boolean requireNonBrowser) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(uriText));
        intent.addCategory(Intent.CATEGORY_BROWSABLE);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (requireNonBrowser && Build.VERSION.SDK_INT >= 30) {
            intent.addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER);
        }
        return intent;
    }

    private static Intent buildHardenedIntent(IntentUris.ParsedIntent parsed) {
        String action = parsed.action != null ? parsed.action : Intent.ACTION_VIEW;
        Intent intent = new Intent(action, Uri.parse(parsed.dataUri));
        intent.setComponent(null);
        intent.setSelector(null);
        intent.addCategory(Intent.CATEGORY_BROWSABLE);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= 30) {
            intent.addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER);
        }
        if (parsed.packageName != null) {
            intent.setPackage(parsed.packageName);
        }
        return intent;
    }

    private static boolean tryStart(Context context, Intent intent) {
        try {
            context.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException ignored) {
            return false;
        }
    }

    private static boolean hasHandler(Context context, Intent intent) {
        PackageManager pm = context.getPackageManager();
        if (pm == null) return false;
        try {
            return pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) != null;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static boolean hasNonBrowserHandler(Context context, Intent intent) {
        PackageManager pm = context.getPackageManager();
        if (pm == null) return false;
        String self = context.getPackageName();
        try {
            java.util.HashSet<String> genericBrowsers = new java.util.HashSet<>();
            Intent probe = new Intent(Intent.ACTION_VIEW, Uri.parse("https://invalid.jarvis-probe.example/"))
                    .addCategory(Intent.CATEGORY_BROWSABLE);
            List<ResolveInfo> browsers = pm.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY);
            if (browsers != null) {
                for (ResolveInfo b : browsers) {
                    if (b.activityInfo != null && b.activityInfo.packageName != null) {
                        genericBrowsers.add(b.activityInfo.packageName);
                    }
                }
            }
            List<ResolveInfo> resolved = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY);
            if (resolved == null) return false;
            for (ResolveInfo info : resolved) {
                if (info.activityInfo == null) continue;
                String pkg = info.activityInfo.packageName;
                if (pkg == null || pkg.equals(self) || genericBrowsers.contains(pkg)) continue;
                if (ExternalLinks.isBlockedPackage(pkg, self)) continue;
                return true;
            }
        } catch (RuntimeException ignored) {}
        return false;
    }

    private static boolean hasNonSelfHandler(Context context, Intent intent) {
        PackageManager pm = context.getPackageManager();
        if (pm == null) return false;
        String self = context.getPackageName();
        try {
            ResolveInfo info = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY);
            if (info == null || info.activityInfo == null) return true;
            String pkg = info.activityInfo.packageName;
            return pkg != null && !pkg.equals(self) && !ExternalLinks.isBlockedPackage(pkg, self);
        } catch (RuntimeException ignored) {
            return true;
        }
    }
}
