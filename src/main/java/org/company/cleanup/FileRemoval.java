package org.company.cleanup;

import java.awt.Desktop;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.attribute.BasicFileAttributeView;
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
import org.company.cleanup.Cleaner.Scope;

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
        Path brewRoot = policy.homebrew.directory();
        Set<Path> retained = Set.of();
        boolean previewFailed = false;
        if (files.stream().anyMatch(file -> file.root().equals(brewRoot))) {
            try {
                if (!brewRoot.toRealPath().equals(brewRoot)) throw new IOException("Homebrew cache changed");
                retained = policy.homebrew.retained(ignored);
            } catch (IOException | SecurityException e) {
                previewFailed = true;
            }
        }
        for (Candidate file : files) {
            Path path = file.path();
            try {
                if (path.startsWith(brewRoot) && (previewFailed || !file.root().equals(brewRoot) || retained.contains(path))) {
                    skipped.put(path, previewFailed ? "access" : "excluded");
                    continue;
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
                } else if (file.scope() == Scope.TRASH) {
                    if (deleteFromTrash(file)) removed.add(path);
                    else skipped.put(path, "changed");
                } else if (moveToTrash.test(path)) {
                    removed.add(path);
                } else {
                    skipped.put(path, "trashFailed");
                }
            } catch (NoSuchFileException e) {
                skipped.put(path, "changed");
            } catch (IOException | RuntimeException e) {
                skipped.put(path, "access");
            }
        }
        return new Outcome(removed, skipped);
    }

    private static boolean moveToSystemTrash(Path path) {
        if (!Desktop.isDesktopSupported()) return false;
        Desktop desktop = Desktop.getDesktop();
        return desktop.isSupported(Desktop.Action.MOVE_TO_TRASH) && desktop.moveToTrash(path.toFile());
    }

    private static boolean deleteFromTrash(Candidate file) throws IOException {
        Path root = file.path().getRoot();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(root)) {
            if (!(stream instanceof SecureDirectoryStream<Path> secure)) {
                throw new FileSystemException(root.toString(), null, "Secure directory access unavailable");
            }
            return deleteRelative(secure, root.relativize(file.path()), file);
        }
    }

    // Keep parent directory handles open so changes to a symlink cannot redirect deletion.
    private static boolean deleteRelative(SecureDirectoryStream<Path> parent, Path relative, Candidate file)
        throws IOException {
        Path name = relative.getName(0);
        if (relative.getNameCount() > 1) {
            try (var next = parent.newDirectoryStream(name, LinkOption.NOFOLLOW_LINKS)) {
                return deleteRelative(next, relative.subpath(1, relative.getNameCount()), file);
            }
        }
        var view = parent.getFileAttributeView(name, BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
        if (!file.matches(view.readAttributes())) return false;
        parent.deleteFile(name);
        return true;
    }
}
