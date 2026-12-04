package dev.jarvis.browser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class ArchiveSmoke {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("jarvis-archive-test");
        Path valid = archive(root.resolve("valid.zip"), "index.html", "assets/app.js");
        Path extracted = Files.createDirectory(root.resolve("valid"));
        Projects.extract(valid.toFile(), extracted.toFile());
        if (!Files.isRegularFile(extracted.resolve("index.html")) ||
                !Files.isRegularFile(extracted.resolve("assets/app.js"))) throw new AssertionError("Missing assets");

        for (String invalid : new String[]{"../outside", "/outside", "nested/../../outside", "nested\\outside"}) {
            Path zip = archive(root.resolve("invalid.zip"), invalid);
            Path reject = Files.createTempDirectory(root, "reject");
            try {
                Projects.extract(zip.toFile(), reject.toFile());
                throw new AssertionError("Accepted an invalid archive path");
            } catch (IOException expected) { }
        }
        if (Files.exists(root.resolve("outside"))) throw new AssertionError("Wrote outside the project");
        System.out.println("Archive checks passed");
    }

    private static Path archive(Path path, String... files) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(path))) {
            for (String file : files) {
                out.putNextEntry(new ZipEntry(file));
                out.write(new byte[]{1});
                out.closeEntry();
            }
        }
        return path;
    }
}
