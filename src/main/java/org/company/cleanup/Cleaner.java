package org.company.cleanup;

import lombok.extern.slf4j.Slf4j;

import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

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

    public record Scan(List<Candidate> files, Map<Path, String> skipped, Map<Path, Path> accessFolders) {}
    public record Outcome(Set<Path> removed, Map<Path, String> skipped, Map<Path, Path> accessFolders) {}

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

    public int scanWorkerCount() {
        return LogicalProcessors.COUNT;
    }

    public Scan scan(Scope requested, Collection<Path> folders, Set<Path> ignored, int days) {
        return scan(requested, folders, ignored, days, (worker, path) -> {});
    }

    public Scan scan(Scope requested, Collection<Path> folders, Set<Path> ignored, int days,
                     BiConsumer<Integer, Path> progress) {
        Instant cutoff = Instant.now().minus(Duration.ofDays(days));
        var scan = new ParallelScan(policy, requested, roots(requested, folders), ignored, cutoff, progress, scanWorkerCount()).run();
        log.info("Scanned {}: {} candidates, {} skipped", requested, scan.files().size(), scan.skipped().size());
        return scan;
    }

    public Outcome remove(Collection<Candidate> files, Set<Path> ignored, Collection<Path> allowedRoots, int days) {
        Instant cutoff = Instant.now().minus(Duration.ofDays(days));
        Outcome outcome = removal.remove(files, ignored, allowedRoots, cutoff);
        log.info("Cleanup finished: {} removed, {} skipped", outcome.removed().size(), outcome.skipped().size());
        return outcome;
    }
}
