package org.company.cleanup;

import java.awt.Desktop;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import org.company.cleanup.Cleaner.Candidate;
import org.company.cleanup.Cleaner.Outcome;

final class FileRemoval {
    private final CleanupPolicy policy;
    private final Predicate<Path> moveToTrash;

    FileRemoval(CleanupPolicy policy) {
        this(policy, FileRemoval::moveToSystemTrash);
    }

    FileRemoval(CleanupPolicy policy, Predicate<Path> moveToTrash) {
        this.policy = policy;
        this.moveToTrash = moveToTrash;
    }

    Outcome remove(Collection<Candidate> files, Set<Path> ignored, Collection<Path> allowedRoots, Instant cutoff) {
        Set<Path> roots = Set.copyOf(allowedRoots);
        Set<Path> removed = new HashSet<>();
        Map<Path, String> skipped = new LinkedHashMap<>();
        Map<Path, Path> accessFolders = new LinkedHashMap<>();
        Path brewRoot = policy.homebrew.directory();
        Set<Path> retained = Set.of();
        Exception previewFailure = null;
        if (files.stream().anyMatch(file -> file.root().equals(brewRoot))) {
            try {
                if (!brewRoot.toRealPath().equals(brewRoot)) throw new IOException("Homebrew cache changed");
                retained = policy.homebrew.retained(ignored);
            } catch (IOException | SecurityException e) {
                previewFailure = e;
            }
        }
        for (Candidate file : files) {
            Path path = file.path();
            try {
                if (path.startsWith(brewRoot)) {
                    if (previewFailure != null) {
                        if (MacAccess.denied(previewFailure)) {
                            skipped.put(path, "access");
                            accessFolders.put(path, brewRoot);
                        } else {
                            skipped.put(path, "error");
                        }
                        continue;
                    }
                    if (!file.root().equals(brewRoot) || retained.contains(path)) {
                        skipped.put(path, "excluded");
                        continue;
                    }
                }
                if (!policy.allowsRoot(file.scope(), file.root(), roots)
                    || !path.startsWith(file.root()) || path.equals(file.root())
                    || CleanupPolicy.isIgnored(path, ignored) || policy.excludes(path, file.scope(), file.root())
                    || !path.toRealPath().equals(path)) {
                    skipped.put(path, "excluded");
                    continue;
                }
                BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (!file.matches(attrs) || policy.classify(path, file.scope(), attrs, cutoff) == CleanupPolicy.Match.SKIP) {
                    skipped.put(path, "changed");
                } else if (moveToTrash.test(path)) {
                    removed.add(path);
                } else {
                    skipped.put(path, "trashFailed");
                }
            } catch (NoSuchFileException e) {
                skipped.put(path, "changed");
            } catch (IOException | RuntimeException e) {
                if (MacAccess.denied(e)) {
                    skipped.put(path, "access");
                    accessFolders.put(path, path.getParent());
                } else {
                    skipped.put(path, "error");
                }
            }
        }
        return new Outcome(removed, skipped, accessFolders);
    }

    private static boolean moveToSystemTrash(Path path) {
        if (!Desktop.isDesktopSupported()) return false;
        Desktop desktop = Desktop.getDesktop();
        return desktop.isSupported(Desktop.Action.MOVE_TO_TRASH) && desktop.moveToTrash(path.toFile());
    }
}
