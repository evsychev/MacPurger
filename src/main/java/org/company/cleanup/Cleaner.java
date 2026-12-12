package org.company.cleanup;

import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

@Slf4j
public final class Cleaner {
    public enum Scope { STANDARD, CUSTOM, DOWNLOADS }

    public record Candidate(Path path, Path root, Scope scope, Object key, long bytes, FileTime modified,
                            boolean preselected) {
        boolean matches(BasicFileAttributes attributes) {
            return attributes.isRegularFile() && key.equals(attributes.fileKey())
                && bytes == attributes.size() && modified.equals(attributes.lastModifiedTime());
        }
    }

    public record Scan(List<Candidate> files, Map<Path, String> skipped) {}
    public record Outcome(Set<Path> removed, Map<Path, String> skipped) {}

    private final CleanupPolicy policy;
    private final FileRemoval removal;

    public Cleaner(Path home) {
        this(new CleanupPolicy(home));
    }

    Cleaner(CleanupPolicy policy) {
        this.policy = policy;
        removal = new FileRemoval(policy);
    }

    public List<Path> roots(Scope scope, Collection<Path> folders) {
        return policy.roots(scope, folders);
    }

    public Scan scan(Scope requested, Collection<Path> folders, Set<Path> ignored, int days) {
        return scan(requested, folders, ignored, days, path -> {});
    }

    public Scan scan(Scope requested, Collection<Path> folders, Set<Path> ignored, int days, Consumer<Path> progress) {
        Map<Path, Candidate> candidates = new LinkedHashMap<>();
        Map<Path, String> skipped = new LinkedHashMap<>();
        Instant cutoff = Instant.now().minus(Duration.ofDays(days));
        for (Path root : roots(requested, folders)) {
            Scope scope = policy.scopeForRoot(requested, root);
            if (Thread.currentThread().isInterrupted()) break;
            if (CleanupPolicy.isIgnored(root, ignored)) continue;
            try {
                if (policy.excludes(root, scope, root) || !root.toRealPath().equals(root)) {
                    skipped.put(root, "excluded");
                    continue;
                }
                BasicFileAttributes attributes = Files.readAttributes(root, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (!attributes.isDirectory()) {
                    skipped.put(root, "excluded");
                    continue;
                }
                boolean brew = root.equals(policy.homebrew.directory()) && scope == Scope.STANDARD;
                if (brew) progress.accept(root);
                Set<Path> retained = brew ? policy.homebrew.retained(ignored) : Set.of();
                Files.walkFileTree(root, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attrs) {
                        if (Thread.currentThread().isInterrupted()) return FileVisitResult.TERMINATE;
                        if (brew && !directory.equals(root)) return FileVisitResult.SKIP_SUBTREE;
                        return ignored.contains(directory) || policy.excludes(directory, scope, root)
                            ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                        if (Thread.currentThread().isInterrupted()) return FileVisitResult.TERMINATE;
                        if (ignored.contains(file) || retained.contains(file) || policy.excludes(file, scope, root))
                            return FileVisitResult.CONTINUE;
                        progress.accept(file);
                        var match = policy.classify(file, scope, attrs, cutoff);
                        if (match != CleanupPolicy.Match.SKIP) {
                            candidates.putIfAbsent(file, new Candidate(file, root, scope,
                                attrs.fileKey(), attrs.size(), attrs.lastModifiedTime(),
                                scope == requested && match == CleanupPolicy.Match.PRESELECT));
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path file, IOException error) {
                        if (!ignored.contains(file)) skipped.put(file, "access");
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult postVisitDirectory(Path directory, IOException error) {
                        if (error != null) skipped.put(directory, "access");
                        return FileVisitResult.CONTINUE;
                    }
                });
            } catch (NoSuchFileException e) {
                if (scope == Scope.CUSTOM) skipped.put(root, "access");
            } catch (IOException | SecurityException e) {
                skipped.put(root, "access");
            }
        }
        List<Candidate> sorted = candidates.values().stream()
            .sorted(Comparator.comparingLong(Candidate::bytes).reversed().thenComparing(Candidate::path))
            .toList();
        log.info("Scanned {}: {} candidates, {} skipped", requested, sorted.size(), skipped.size());
        return new Scan(sorted, skipped);
    }

    public Outcome remove(Collection<Candidate> files, Set<Path> ignored, Collection<Path> allowedRoots, int days) {
        Instant cutoff = Instant.now().minus(Duration.ofDays(days));
        Outcome outcome = removal.remove(files, ignored, allowedRoots, cutoff);
        log.info("Cleanup finished: {} removed, {} skipped", outcome.removed().size(), outcome.skipped().size());
        return outcome;
    }
}
