package dev.jarvis.browser;

import android.content.ContentResolver;
import android.net.Uri;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class Projects {
    private static final long MAX_ARCHIVE = 50L * 1024 * 1024;
    private static final long MAX_EXPANDED = 200L * 1024 * 1024;
    private final File root;
    Projects(File files) { root = new File(files, "projects"); }

    static final class Project {
        private final String id;
        private final String title;
        private final File directory;
        Project(String id, String title, File directory) {
            this.id = id;
            this.title = title;
            this.directory = directory;
        }
        String id() { return id; }
        String title() { return title; }
        File directory() { return directory; }
    }

    List<Project> list() {
        List<Project> result = new ArrayList<>();
        File[] directories = root.listFiles();
        if (directories != null) for (File directory : directories) {
            Project project = get(directory.getName());
            if (project != null) result.add(project);
        }
        result.sort(Comparator.comparing(Project::title, String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    Project get(String id) {
        if (id == null || !id.matches("[a-f0-9]{32}")) return null;
        File home = new File(root, id);
        try {
            String revision = new String(new AtomicFile(new File(home, "current")).readFully(), StandardCharsets.UTF_8);
            if (!revision.matches("[a-f0-9]{32}")) return null;
            File version = new File(home, revision);
            File content = new File(version, "content");
            File entry = entryRoot(content);
            String title = new String(Files.readAllBytes(new File(version, "title").toPath()), StandardCharsets.UTF_8);
            return new Project(id, title, entry);
        } catch (IOException e) { return null; }
    }

    synchronized String install(ContentResolver resolver, Uri uri, String title, String existingId) throws IOException {
        if (existingId != null && get(existingId) == null) throw new IOException("Project was removed.");
        String id = existingId == null ? randomId() : existingId;
        File home = new File(root, id);
        String revision = randomId();
        File version = new File(home, revision);
        File destination = new File(version, "content");
        if (!destination.mkdirs()) throw new IOException("Cannot create import folder.");
        File archive = new File(version, "import.zip");
        boolean activated = false;
        try {
            try (InputStream input = resolver.openInputStream(uri);
                 OutputStream output = new FileOutputStream(archive)) {
                if (input == null) throw new IOException("Cannot read ZIP.");
                copy(input, output, MAX_ARCHIVE);
            }
            extract(archive, destination);
            entryRoot(destination);
            Files.write(new File(version, "title").toPath(), title.getBytes(StandardCharsets.UTF_8));
            Files.delete(archive.toPath());
            AtomicFile current = new AtomicFile(new File(home, "current"));
            FileOutputStream stream = current.startWrite();
            try {
                stream.write(revision.getBytes(StandardCharsets.UTF_8));
                current.finishWrite(stream);
                activated = true;
            } catch (IOException e) {
                current.failWrite(stream);
                throw e;
            }
            File[] versions = home.listFiles(File::isDirectory);
            if (versions != null) for (File obsolete : versions) {
                if (!obsolete.equals(version)) delete(obsolete);
            }
            return id;
        } finally {
            if (!activated) delete(version);
        }
    }

    static void extract(File archive, File destination) throws IOException {
        try (ZipFile zip = new ZipFile(archive)) {
            if (zip.size() > 5000) throw new IOException("Too many files.");
            long remaining = MAX_EXPANDED;
            Set<String> paths = new HashSet<>();
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (name.length() > 400 || name.indexOf('\\') >= 0 || name.startsWith("/")
                        || name.indexOf(':') >= 0 || name.codePoints().anyMatch(Character::isISOControl)) {
                    throw new IOException("Invalid ZIP path.");
                }
                String path = entry.isDirectory() ? name.substring(0, name.length() - 1) : name;
                String[] segments = path.split("/", -1);
                if (segments.length > 20) throw new IOException("ZIP path too deep.");
                for (String segment : segments) {
                    if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                        throw new IOException("Invalid ZIP path.");
                    }
                }
                if (!paths.add(path)) throw new IOException("Duplicate ZIP path.");
                if (segments[0].equals("__MACOSX") || segments[segments.length - 1].equals(".DS_Store")) continue;
                File target = new File(destination, path);
                if (!target.getCanonicalFile().toPath().startsWith(destination.getCanonicalFile().toPath())) {
                    throw new IOException("ZIP path escapes the project.");
                }
                File folder = entry.isDirectory() ? target : target.getParentFile();
                if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Conflicting ZIP paths.");
                if (!entry.isDirectory()) {
                    if (!target.createNewFile()) throw new IOException("Conflicting ZIP paths.");
                    try (InputStream input = zip.getInputStream(entry); OutputStream output = new FileOutputStream(target)) {
                        remaining -= copy(input, output, remaining);
                    }
                }
            }
        }
    }

    private static File entryRoot(File root) throws IOException {
        if (new File(root, "index.html").isFile()) return root;
        File[] children = root.listFiles();
        if (children != null && children.length == 1 && children[0].isDirectory()
                && new File(children[0], "index.html").isFile()) return children[0];
        throw new IOException("ZIP needs index.html at its root or inside one enclosing folder.");
    }

    private static long copy(InputStream input, OutputStream output, long maximum) throws IOException {
        byte[] buffer = new byte[16384];
        long written = 0;
        int count;
        while ((count = input.read(buffer)) != -1) {
            written += count;
            if (written > maximum) throw new IOException("ZIP exceeds the size limit.");
            output.write(buffer, 0, count);
        }
        return written;
    }

    private static String randomId() { return UUID.randomUUID().toString().replace("-", ""); }
    private static void delete(File path) {
        File[] files = path.listFiles();
        if (files != null) for (File file : files) delete(file);
        path.delete();
    }
}
