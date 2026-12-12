package org.company.cleanup;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.FileVisitResult;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.OptionalLong;

public final class SystemTrash {
    private SystemTrash() {}

    public record Summary(long items, OptionalLong bytes) {}

    public static Summary summarize() throws IOException, InterruptedException {
        String output = finder("""
            tell application id "com.apple.finder"
                set entries to URL of every item of trash
            end tell
            set AppleScript's text item delimiters to linefeed
            return entries as text
            """);
        var entries = output.lines().distinct().toList();
        OptionalLong bytes = totalSize(entries);
        if (bytes.isEmpty()) bytes = finderSize(entries.size());
        return new Summary(entries.size(), bytes);
    }

    private static OptionalLong finderSize(long expectedCount) throws InterruptedException {
        try {
            String result = finder("""
                with timeout of 15 seconds
                    tell application id "com.apple.finder" to set entrySizes to size of every item of trash
                end timeout
                if (count entrySizes) is not %d then return ""
                set totalBytes to 0
                repeat with entrySize in entrySizes
                    set byteCount to contents of entrySize
                    if byteCount is missing value then return ""
                    if byteCount < 0 then return ""
                    set totalBytes to totalBytes + byteCount
                end repeat
                return totalBytes as text
                """.formatted(expectedCount));
            if (result.isEmpty()) return OptionalLong.empty();
            return OptionalLong.of(new java.math.BigDecimal(result.replace(",", ".")).longValueExact());
        } catch (IOException | NumberFormatException | ArithmeticException e) {
            return OptionalLong.empty();
        }
    }

    public static void openAccessSettings() throws IOException, InterruptedException {
        var process = new ProcessBuilder("/usr/bin/open",
            "x-apple.systempreferences:com.apple.preference.security?Privacy_AllFiles").start();
        if (process.waitFor() != 0) throw new IOException("Could not open macOS Privacy & Security");
    }

    private static OptionalLong totalSize(Iterable<String> entries) {
        long[] bytes = {0};
        var visitor = new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                if (attributes.isRegularFile()) bytes[0] = Math.addExact(bytes[0], attributes.size());
                return FileVisitResult.CONTINUE;
            }
        };
        try {
            for (String entry : entries) Files.walkFileTree(Path.of(URI.create(entry)), visitor);
            return OptionalLong.of(bytes[0]);
        } catch (IOException | IllegalArgumentException | ArithmeticException | SecurityException unavailable) {
            return OptionalLong.empty();
        }
    }

    public static void empty() throws IOException, InterruptedException {
        finder("tell application id \"com.apple.finder\" to empty trash");
    }

    private static String finder(String script) throws IOException, InterruptedException {
        Process process = new ProcessBuilder("/usr/bin/osascript", "-e", script)
            .redirectErrorStream(true).start();
        try (var output = process.getInputStream()) {
            process.getOutputStream().close();
            String details = new String(output.readAllBytes(), StandardCharsets.UTF_8).strip();
            if (process.waitFor() != 0) throw new IOException(details);
            return details;
        } finally {
            if (process.isAlive()) process.destroy();
        }
    }
}
