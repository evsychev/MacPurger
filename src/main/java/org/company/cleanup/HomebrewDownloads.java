package org.company.cleanup;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

final class HomebrewDownloads {
    private static final Pattern DOWNLOAD = Pattern.compile("[0-9a-f]{64}--.+");
    private static final Pattern REMOVAL = Pattern.compile("Would remove: (/.+) \\([^()]*\\)");
    private final Path cache;
    private final Path executable;

    HomebrewDownloads(Path home) {
        this(cacheDirectory(home), List.of(Path.of("/opt/homebrew/bin/brew"), Path.of("/usr/local/bin/brew"))
            .stream().filter(Files::isExecutable).findFirst().orElse(null));
    }

    HomebrewDownloads(Path cache, Path executable) {
        this.cache = cache;
        this.executable = executable;
    }

    private static Path cacheDirectory(Path home) {
        String configured = System.getenv("HOMEBREW_CACHE");
        if (configured != null && Path.of(configured).isAbsolute()) return Path.of(configured).normalize();
        return home.toAbsolutePath().normalize().resolve("Library/Caches/Homebrew");
    }

    Path directory() {
        return cache.resolve("downloads");
    }

    boolean isDownload(Path path) {
        if (!directory().equals(path.getParent())) return false;
        String name = path.getFileName().toString();
        return DOWNLOAD.matcher(name).matches()
            && !name.endsWith(".incomplete") && !name.endsWith(".part") && !name.endsWith(".tmp");
    }

    // brew reports cache aliases, while the actual bytes live in downloads/.
    // As in Homebrew's cleanup_unreferenced_downloads, an orphan has no aliases.
    Set<Path> retained(Set<Path> ignored) throws IOException {
        Map<Path, Path> aliases = new HashMap<>();
        for (Path parent : List.of(cache, cache.resolve("Cask"))) {
            if (Files.notExists(parent, LinkOption.NOFOLLOW_LINKS)) continue;
            if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)) throw new IOException(parent.toString());
            try (var entries = Files.newDirectoryStream(parent)) {
                for (Path alias : entries) {
                    if (!Files.readAttributes(alias, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isSymbolicLink()) continue;
                    Path target = parent.resolve(Files.readSymbolicLink(alias)).normalize();
                    if (isDownload(target)) aliases.put(alias, target);
                }
            }
        }
        // API and artifact caches may share downloads with formulae. Keep these
        // references regardless of what the general cleanup command proposes.
        Set<Path> retained = new HashSet<>();
        for (String folder : List.of("api", "api-source", "gh-actions-artifact")) {
            Path root = cache.resolve(folder);
            if (Files.notExists(root, LinkOption.NOFOLLOW_LINKS)) continue;
            try (var links = Files.find(root, Integer.MAX_VALUE, (path, attrs) -> attrs.isSymbolicLink())) {
                var iterator = links.iterator();
                while (iterator.hasNext()) {
                    Path link = iterator.next();
                    retained.add(link.getParent().resolve(Files.readSymbolicLink(link)).normalize());
                }
            } catch (java.io.UncheckedIOException e) {
                throw e.getCause();
            }
        }
        if (aliases.isEmpty()) return retained;
        Set<Path> obsolete = executable == null ? Set.of() : preview();
        aliases.forEach((alias, target) -> {
            if (!obsolete.contains(alias) || CleanupPolicy.isIgnored(alias, ignored)) retained.add(target);
        });
        return retained;
    }

    private Set<Path> preview() throws IOException {
        var builder = new ProcessBuilder(executable.toString(), "cleanup", "--dry-run");
        builder.directory(cache.toFile());
        builder.environment().put("HOMEBREW_CACHE", cache.toString());
        builder.environment().put("HOMEBREW_NO_INSTALL_FROM_API", "1");
        builder.environment().put("HOMEBREW_NO_AUTO_UPDATE", "1");
        builder.environment().put("HOMEBREW_NO_ANALYTICS", "1");
        builder.environment().put("HOMEBREW_NO_AUTOREMOVE", "1");
        builder.environment().put("HOMEBREW_NO_COLOR", "1");
        builder.environment().put("LC_ALL", "C");
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        Process process = builder.start();
        try {
            process.getOutputStream().close();
            var reader = new FutureTask<>(() -> {
                Set<Path> paths = new HashSet<>();
                try (var lines = process.inputReader(StandardCharsets.UTF_8)) {
                    String line;
                    while ((line = lines.readLine()) != null) {
                        var match = REMOVAL.matcher(line);
                        if (match.matches()) paths.add(Path.of(match.group(1)));
                    }
                }
                return paths;
            });
            Thread.startVirtualThread(reader);
            if (!process.waitFor(60, TimeUnit.SECONDS) || process.exitValue() != 0)
                throw new IOException("Homebrew cleanup preview failed");
            return reader.get(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IOException(e);
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        }
    }
}
