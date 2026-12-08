package org.company;

import java.awt.Desktop;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.FileTime;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;

final class Cleaner {
    enum Scope { STANDARD, CUSTOM, DOWNLOADS, TRASH }
    record Candidate(Path path, Path root, Scope scope, Object key, long bytes, FileTime modified) {}
    record Scan(List<Candidate> files, Map<Path,String> skipped) {}
    record Outcome(Set<Path> removed, Map<Path,String> skipped) {}

    private static final Pattern ROTATED = Pattern.compile(".+\\.log\\.(?:[0-9]+(?:\\.gz)?|gz)");
    private final Path home, logs, diagnostics, cache, downloads, trash;
    private final List<Path> protectedRoots;

    Cleaner(Path home) {
        this.home = home.toAbsolutePath().normalize();
        logs = this.home.resolve("Library/Logs");
        diagnostics = logs.resolve("DiagnosticReports");
        cache = this.home.resolve("Library/Caches/com.macpurger.cleaner");
        downloads = this.home.resolve("Downloads");
        trash = this.home.resolve(".Trash");
        protectedRoots = List.of(this.home.resolve("Library/Application Support"),
            this.home.resolve("Library/Containers"), this.home.resolve("Library/Group Containers"),
            this.home.resolve("Library/Developer/Xcode/Archives"), this.home.resolve("Library/Developer/CoreSimulator"),
            Path.of("/private/var/folders"), Path.of("/System"), Path.of("/Library"), Path.of("/usr"),
            Path.of("/bin"), Path.of("/sbin"), Path.of("/Applications"));
    }

    List<Path> roots(Scope scope, Collection<Path> folders) {
        return switch (scope) {
            case STANDARD -> List.of(cache, logs);
            case DOWNLOADS -> List.of(downloads);
            case TRASH -> List.of(trash);
            case CUSTOM -> List.copyOf(folders);
        };
    }

    private boolean excluded(Path path, Scope scope) {
        if (scope != Scope.TRASH && path.startsWith(trash)) return true;
        if (protectedRoots.stream().anyMatch(path::startsWith)) return true;
        // A broad custom root must not bypass the cache, downloads or trash rules.
        if (scope == Scope.CUSTOM && path.startsWith(home.resolve("Library/Caches")) && !path.startsWith(cache)) return true;
        for (Path component : path) {
            String name = component.toString().toLowerCase(Locale.ROOT);
            if (name.endsWith(".app") || name.endsWith(".photoslibrary") || name.equals(".git")
                || name.endsWith(".backupbundle") || name.endsWith(".sparsebundle")) return true;
        }
        return false;
    }

    private boolean eligible(Path path, Scope scope, BasicFileAttributes attrs, Instant cutoff) {
        if (!attrs.isRegularFile() || attrs.fileKey() == null) return false;
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (scope == Scope.TRASH) return !name.equals(".ds_store") && path.startsWith(trash);
        if (attrs.lastModifiedTime().toInstant().isAfter(cutoff)) return false;
        if (scope == Scope.DOWNLOADS) return name.endsWith(".zip") || name.endsWith(".dmg") || name.endsWith(".pkg");
        if (path.startsWith(cache)) return true;
        if (path.startsWith(diagnostics)) return name.endsWith(".ips") || name.endsWith(".crash");
        return ROTATED.matcher(name).matches() || (scope == Scope.CUSTOM && (name.endsWith(".tmp") || name.endsWith(".part")));
    }

    Scan scan(Scope scope, Collection<Path> folders, Set<Path> ignored, int days) {
        Map<Path,Candidate> results = new LinkedHashMap<>();
        Map<Path,String> skipped = new LinkedHashMap<>();
        Instant cutoff = Instant.now().minus(Duration.ofDays(days));
        for (Path root : roots(scope,folders)) {
            try {
                if (!root.toRealPath().equals(root) || excluded(root,scope)) {
                    skipped.put(root,"excluded");
                    continue;
                }
                Files.walkFileTree(root,new SimpleFileVisitor<>() {
                    @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                        if (Thread.currentThread().isInterrupted()) return FileVisitResult.TERMINATE;
                        return excluded(dir,scope) || ignored.contains(dir) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                    }
                    @Override public FileVisitResult visitFile(Path file,BasicFileAttributes attrs) {
                        if (!ignored.contains(file) && !excluded(file,scope) && eligible(file,scope,attrs,cutoff))
                            results.putIfAbsent(file,new Candidate(file,root,scope,attrs.fileKey(),attrs.size(),attrs.lastModifiedTime()));
                        return FileVisitResult.CONTINUE;
                    }
                    @Override public FileVisitResult visitFileFailed(Path file,IOException error) {
                        if (!ignored.contains(file)) skipped.put(file,"access");
                        return FileVisitResult.CONTINUE;
                    }
                });
            } catch (NoSuchFileException e) {
                if (scope == Scope.CUSTOM) skipped.put(root,"access");
            } catch (IOException | SecurityException e) { skipped.put(root,"access"); }
        }
        return new Scan(results.values().stream().sorted(Comparator.comparingLong(Candidate::bytes).reversed()
            .thenComparing(Candidate::path)).toList(), skipped);
    }

    Outcome remove(Collection<Candidate> files, Set<Path> ignored, Collection<Path> allowedRoots, int days) {
        Set<Path> removed = new HashSet<>();
        Map<Path,String> skipped = new LinkedHashMap<>();
        Instant cutoff = Instant.now().minus(Duration.ofDays(days));
        for (Candidate f : files) {
            Path path = f.path();
            try {
                if (ignored.contains(path) || !allowedRoots.contains(f.root()) || !path.startsWith(f.root())
                    || excluded(path,f.scope()) || !path.toRealPath().equals(path)) {
                    skipped.put(path,"excluded");
                    continue;
                }
                var attrs = Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
                if (!eligible(path,f.scope(),attrs,cutoff) || !f.key().equals(attrs.fileKey())
                    || f.bytes()!=attrs.size() || !f.modified().equals(attrs.lastModifiedTime())) {
                    skipped.put(path,"changed");
                    continue;
                }
                if (f.scope()==Scope.TRASH) {
                    if (!f.root().equals(trash)) { skipped.put(path,"excluded"); continue; }
                    if (!deleteFromTrash(f)) { skipped.put(path,"changed"); continue; }
                } else if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.MOVE_TO_TRASH)
                    || !Desktop.getDesktop().moveToTrash(path.toFile())) {
                    skipped.put(path,"trashFailed");
                    continue;
                }
                removed.add(path);
            } catch (NoSuchFileException e) { skipped.put(path,"changed"); }
            catch (IOException | RuntimeException e) { skipped.put(path,"access"); }
        }
        return new Outcome(removed, skipped);
    }
    // Hold each parent directory open while descending; a replaced symlink cannot
    // redirect permanent deletion into a different tree.
    private boolean deleteFromTrash(Candidate file) throws IOException {
        Path path = file.path();
        try (DirectoryStream<Path> root = Files.newDirectoryStream(path.getRoot())) {
            if (!(root instanceof SecureDirectoryStream<Path> secure)) return false;
            return deleteRelative(secure, path.getRoot().relativize(path), file);
        }
    }

    private boolean deleteRelative(SecureDirectoryStream<Path> parent, Path relative, Candidate file) throws IOException {
        Path name = relative.getName(0);
        if (relative.getNameCount() > 1) {
            try (var next = parent.newDirectoryStream(name, LinkOption.NOFOLLOW_LINKS)) {
                return deleteRelative(next, relative.subpath(1,relative.getNameCount()),file);
            }
        }
        var attrs = parent.getFileAttributeView(name,BasicFileAttributeView.class,LinkOption.NOFOLLOW_LINKS).readAttributes();
        if (!attrs.isRegularFile() || !file.key().equals(attrs.fileKey()) ||
            file.bytes() != attrs.size() || !file.modified().equals(attrs.lastModifiedTime())) return false;
        parent.deleteFile(name);
        return true;
    }

}
