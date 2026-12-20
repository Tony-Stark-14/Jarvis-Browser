package dev.jarvis.browser;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.webkit.MimeTypeMap;
import android.widget.Toast;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class Downloads {
    private static final String CHANNEL_ID = "jarvis_downloads";
    private static final String APK_MIME = "application/vnd.android.package-archive";
    private static final String MOBILE_UA =
            "Mozilla/5.0 (Android 14; Mobile; rv:132.0) Gecko/132.0 Firefox/132.0";

    interface Listener {
        void onDownloadUpdated(BrowserStore.DownloadEntry entry);
    }

    interface UrlFetcher {
        FetchedResponse fetch(String url) throws IOException;
    }

    static final class FetchedResponse implements AutoCloseable {
        final int statusCode;
        final String location;
        final String contentDisposition;
        final String contentType;
        final long contentLength;
        final InputStream body;
        private final AutoCloseable onClose;

        FetchedResponse(
                int statusCode,
                String location,
                String contentDisposition,
                String contentType,
                long contentLength,
                InputStream body,
                AutoCloseable onClose
        ) {
            this.statusCode = statusCode;
            this.location = location;
            this.contentDisposition = contentDisposition;
            this.contentType = contentType;
            this.contentLength = contentLength;
            this.body = body;
            this.onClose = onClose;
        }

        @Override public void close() {
            closeQuietly(body);
            if (onClose != null) {
                try {
                    onClose.close();
                } catch (Exception ignored) {}
            }
        }
    }

    private final Context appContext;
    private final BrowserStore store;
    private final UrlFetcher fetcher;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private volatile Listener listener;

    Downloads(Context context, BrowserStore store) {
        this(context, store, PublicBrowser.createUrlFetcher());
    }

    Downloads(Context context, BrowserStore store, UrlFetcher fetcher) {
        this.appContext = context.getApplicationContext();
        this.store = store;
        this.fetcher = fetcher != null ? fetcher : Downloads::fetchViaHttpUrlConnection;
    }

    void setListener(Listener listener) {
        this.listener = listener;
    }

    void enqueueWebResponse(String uri, String contentDisposition, String mimeType, long contentLength, InputStream body) {
        if (!DownloadPolicy.isStreamableDownloadUri(uri)) {
            closeQuietly(body);
            return;
        }
        if (body == null) {
            if (uri != null && uri.trim().toLowerCase(Locale.ROOT).startsWith("data:")) {
                enqueueDataUri(uri, contentDisposition, mimeType);
            } else {
                enqueueUrl(uri, mimeType);
            }
            return;
        }
        final String id = UUID.randomUUID().toString();
        final String resolvedName = DownloadFilenames.resolveFilename(contentDisposition, uri, mimeType);
        final String resolvedMime = effectiveMimeType(resolvedName, mimeType);
        final long createdAt = System.currentTimeMillis();
        BrowserStore.DownloadEntry initial = new BrowserStore.DownloadEntry(
                id, uri, resolvedName, resolvedMime, null,
                contentLength > 0 ? contentLength : -1L, 0L,
                BrowserStore.DownloadEntry.STATUS_IN_PROGRESS, createdAt);
        store.upsertDownload(initial);
        notifyListener(initial);

        executor.execute(() -> {
            try {
                streamToMediaStore(id, uri, resolvedName, resolvedMime, contentLength, body, createdAt);
            } finally {
                closeQuietly(body);
            }
        });
    }

    private void enqueueDataUri(String dataUri, String contentDisposition, String hintedMime) {
        int comma = dataUri.indexOf(',');
        if (comma <= 5) return;
        String meta = dataUri.substring(5, comma);
        String payload = dataUri.substring(comma + 1);
        boolean isBase64 = false;
        String headerMime = hintedMime;
        for (String part : meta.split(";")) {
            String trimmed = part.trim();
            if ("base64".equalsIgnoreCase(trimmed)) {
                isBase64 = true;
            } else if ((headerMime == null || headerMime.isEmpty()) && trimmed.contains("/")) {
                headerMime = trimmed;
            }
        }
        byte[] bytes;
        try {
            if (isBase64) {
                bytes = Base64.getDecoder().decode(payload.replaceAll("\\s+", ""));
            } else {
                bytes = URLDecoder.decode(payload, "UTF-8").getBytes(StandardCharsets.UTF_8);
            }
        } catch (IllegalArgumentException | java.io.UnsupportedEncodingException ignored) {
            String failedName = DownloadFilenames.resolveFilename(contentDisposition, null, headerMime);
            markFailed(UUID.randomUUID().toString(), dataUri, failedName,
                    effectiveMimeType(failedName, headerMime), -1L, 0L, System.currentTimeMillis());
            return;
        }
        enqueueWebResponse(dataUri, contentDisposition, headerMime, bytes.length, new ByteArrayInputStream(bytes));
    }

    void enqueueUrl(String rawUrl, String hintedMime) {
        String target = Navigation.resultDestination(rawUrl);
        if (!DownloadPolicy.isStreamableDownloadUri(target)) return;
        if (target.trim().toLowerCase(Locale.ROOT).startsWith("data:")) {
            enqueueDataUri(target, null, hintedMime);
            return;
        }
        final String id = UUID.randomUUID().toString();
        final String initialName = DownloadFilenames.resolveFilename(null, target, hintedMime);
        final String initialMime = effectiveMimeType(initialName, hintedMime);
        final long createdAt = System.currentTimeMillis();
        BrowserStore.DownloadEntry initial = new BrowserStore.DownloadEntry(
                id, target, initialName, initialMime, null, -1L, 0L,
                BrowserStore.DownloadEntry.STATUS_IN_PROGRESS, createdAt);
        store.upsertDownload(initial);
        notifyListener(initial);

        executor.execute(() -> {
            String current = target;
            try {
                for (int hop = 0; hop <= DownloadPolicy.MAX_REDIRECT_HOPS; hop++) {
                    if (!DownloadPolicy.isStreamableDownloadUri(current)) {
                        markFailed(id, current, initialName, initialMime, -1L, 0L, createdAt);
                        return;
                    }
                    try (FetchedResponse resp = fetcher.fetch(current)) {
                        if (DownloadPolicy.isRedirectStatus(resp.statusCode)) {
                            String next = DownloadPolicy.resolveRedirectTarget(
                                    current, resp.statusCode, resp.location, hop);
                            if (next == null) {
                                markFailed(id, current, initialName, initialMime, -1L, 0L, createdAt);
                                return;
                            }
                            current = next;
                            continue;
                        }
                        if (resp.statusCode < 200 || resp.statusCode >= 300 || resp.body == null) {
                            markFailed(id, current, initialName, initialMime, -1L, 0L, createdAt);
                            return;
                        }
                        String type = (resp.contentType == null || resp.contentType.trim().isEmpty())
                                ? hintedMime : resp.contentType;
                        String resolvedName = DownloadFilenames.resolveFilename(
                                resp.contentDisposition, current, type);
                        String resolvedMime = effectiveMimeType(resolvedName, type);
                        streamToMediaStore(
                                id, current, resolvedName, resolvedMime, resp.contentLength, resp.body, createdAt);
                        return;
                    }
                }
                markFailed(id, target, initialName, initialMime, -1L, 0L, createdAt);
            } catch (IOException | RuntimeException e) {
                markFailed(id, target, initialName, initialMime, -1L, 0L, createdAt);
            }
        });
    }

    static FetchedResponse fetchViaHttpUrlConnection(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("User-Agent", MOBILE_UA);
        conn.setRequestProperty("Accept", "*/*");
        int code = conn.getResponseCode();
        InputStream stream = null;
        if (code >= 200 && code < 300) {
            stream = conn.getInputStream();
        } else {
            InputStream err = conn.getErrorStream();
            closeQuietly(err);
        }
        return new FetchedResponse(
                code,
                conn.getHeaderField("Location"),
                conn.getHeaderField("Content-Disposition"),
                conn.getContentType(),
                conn.getContentLengthLong(),
                stream,
                conn::disconnect);
    }

    private void streamToMediaStore(
            String id,
            String uri,
            String filename,
            String mimeType,
            long contentLength,
            InputStream body,
            long createdAt
    ) {
        ContentResolver resolver = appContext.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, filename);
        values.put(MediaStore.Downloads.MIME_TYPE, mimeType);
        values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
        values.put(MediaStore.Downloads.IS_PENDING, 1);

        Uri collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        Uri itemUri = null;
        long total = contentLength > 0 ? contentLength : -1L;
        long downloaded = 0L;
        try {
            try {
                itemUri = resolver.insert(collection, values);
            } catch (IllegalArgumentException badMime) {
                values.put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream");
                itemUri = resolver.insert(collection, values);
            }
            if (itemUri == null) {
                values.put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream");
                itemUri = resolver.insert(collection, values);
            }
            if (itemUri == null) throw new IOException("MediaStore insert returned null");

            long lastTick = 0L;
            try (OutputStream out = resolver.openOutputStream(itemUri)) {
                if (out == null) throw new IOException("Could not open MediaStore stream");
                byte[] buffer = new byte[16384];
                int read;
                while ((read = body.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    downloaded += read;
                    long now = System.currentTimeMillis();
                    if (now - lastTick >= 150L) {
                        lastTick = now;
                        notifyListener(new BrowserStore.DownloadEntry(
                                id, uri, filename, mimeType, itemUri.toString(),
                                total, downloaded,
                                BrowserStore.DownloadEntry.STATUS_IN_PROGRESS, createdAt));
                    }
                }
                out.flush();
            }

            ContentValues finish = new ContentValues();
            finish.put(MediaStore.Downloads.IS_PENDING, 0);
            resolver.update(itemUri, finish, null, null);

            long finalTotal = total > 0 ? total : downloaded;
            BrowserStore.DownloadEntry completed = new BrowserStore.DownloadEntry(
                    id, uri, filename, mimeType, itemUri.toString(),
                    finalTotal, downloaded,
                    BrowserStore.DownloadEntry.STATUS_COMPLETED, createdAt);
            store.upsertDownload(completed);
            notifyListener(completed);
            postCompletionNotification(completed);
        } catch (IOException | RuntimeException | Error e) {
            if (itemUri != null) {
                try {
                    resolver.delete(itemUri, null, null);
                } catch (RuntimeException ignored) {}
            }
            markFailed(id, uri, filename, mimeType, total, downloaded, createdAt);
        }
    }

    private void markFailed(
            String id,
            String uri,
            String filename,
            String mimeType,
            long totalBytes,
            long downloadedBytes,
            long createdAt
    ) {
        BrowserStore.DownloadEntry failed = new BrowserStore.DownloadEntry(
                id, uri, filename, mimeType, null,
                totalBytes, downloadedBytes,
                BrowserStore.DownloadEntry.STATUS_FAILED, createdAt);
        store.upsertDownload(failed);
        notifyListener(failed);
    }

    private void notifyListener(BrowserStore.DownloadEntry entry) {
        Listener current = listener;
        if (current != null) {
            ui.post(() -> current.onDownloadUpdated(entry));
        }
    }

    private void postCompletionNotification(BrowserStore.DownloadEntry entry) {
        if (Build.VERSION.SDK_INT >= 33 && appContext.checkSelfPermission(
                android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        NotificationManager manager = appContext.getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_DEFAULT);
        manager.createNotificationChannel(channel);

        Intent tapIntent = buildOpenIntent(entry);
        if (tapIntent == null) {
            tapIntent = new Intent(appContext, MainActivity.class)
                    .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        PendingIntent pending = PendingIntent.getActivity(
                appContext,
                entry.id.hashCode(),
                tapIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new Notification.Builder(appContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.jarvis)
                .setContentTitle("Download complete")
                .setContentText(entry.filename + " (" + formatSize(entry.downloadedBytes) + ")")
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build();
        manager.notify(entry.id.hashCode(), notification);
    }

    void openOrInstall(Context context, BrowserStore.DownloadEntry entry) {
        if (entry == null || entry.mediaUri == null || entry.mediaUri.trim().isEmpty()) {
            Toast.makeText(context, "Downloaded file is unavailable.", Toast.LENGTH_SHORT).show();
            return;
        }
        Uri uri = Uri.parse(entry.mediaUri);
        if (isApk(entry)) {
            if (!context.getPackageManager().canRequestPackageInstalls()) {
                Toast.makeText(context,
                        "Allow Jarvis to install unknown apps, then tap Install again.",
                        Toast.LENGTH_LONG).show();
                Intent perm = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + context.getPackageName()))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    context.startActivity(perm);
                } catch (ActivityNotFoundException ignored) {}
                return;
            }
            Intent install = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, APK_MIME)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                context.startActivity(install);
            } catch (ActivityNotFoundException | SecurityException e) {
                Toast.makeText(context, "Could not launch package installer.", Toast.LENGTH_SHORT).show();
            }
            return;
        }

        String mime = entry.mimeType != null && !entry.mimeType.isEmpty() ? entry.mimeType : "*/*";
        Intent view = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(view);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(context, "No app installed to open " + entry.filename, Toast.LENGTH_SHORT).show();
        }
    }

    void deleteDownload(BrowserStore.DownloadEntry entry) {
        if (entry == null) return;
        store.removeDownload(entry.id);
        if (entry.mediaUri != null && !entry.mediaUri.trim().isEmpty()) {
            final Uri target = Uri.parse(entry.mediaUri);
            executor.execute(() -> {
                try {
                    appContext.getContentResolver().delete(target, null, null);
                } catch (RuntimeException ignored) {}
            });
        }
    }

    static boolean isApk(BrowserStore.DownloadEntry entry) {
        if (entry == null) return false;
        if (APK_MIME.equalsIgnoreCase(entry.mimeType)) return true;
        return entry.filename != null && entry.filename.toLowerCase(Locale.ROOT).endsWith(".apk");
    }

    static String formatSize(long bytes) {
        if (bytes < 0) return "";
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    private Intent buildOpenIntent(BrowserStore.DownloadEntry entry) {
        if (entry.mediaUri == null || entry.mediaUri.trim().isEmpty()) return null;
        if (isApk(entry) && !appContext.getPackageManager().canRequestPackageInstalls()) return null;
        String mime = isApk(entry) ? APK_MIME
                : (entry.mimeType != null && !entry.mimeType.isEmpty() ? entry.mimeType : "*/*");
        return new Intent(Intent.ACTION_VIEW)
                .setDataAndType(Uri.parse(entry.mediaUri), mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    private static String effectiveMimeType(String filename, String rawMime) {
        String normalized = DownloadPolicy.normalizeMediaStoreMime(filename, rawMime);
        if (!"application/octet-stream".equals(normalized)) return normalized;
        if (filename != null) {
            int dot = filename.lastIndexOf('.');
            if (dot > 0 && dot < filename.length() - 1) {
                String ext = filename.substring(dot + 1).toLowerCase(Locale.ROOT);
                String mapped = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                if (mapped != null && !mapped.isEmpty()) return mapped;
            }
        }
        return normalized;
    }

    private static void closeQuietly(InputStream input) {
        if (input == null) return;
        try {
            input.close();
        } catch (IOException ignored) {}
    }
}
