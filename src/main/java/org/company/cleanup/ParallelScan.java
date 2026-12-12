package org.company.cleanup;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;

import org.company.cleanup.Cleaner.Candidate;
import org.company.cleanup.Cleaner.Scan;
import org.company.cleanup.Cleaner.Scope;

final class ParallelScan {
    private static final int BATCH_SIZE = 32;
    private static final IntConsumer STOP = worker -> {};

    private record Partition(Path root, Scope scope, boolean brew, Set<Path> retained) {}

    private final CleanupPolicy policy;
    private final Scope requested;
    private final Set<Path> roots;
    private final Set<Path> ignored;
    private final Instant cutoff;
    private final BiConsumer<Integer, Path> progress;
    private final int workers;
    private final LinkedBlockingQueue<IntConsumer> queue = new LinkedBlockingQueue<>();
    private final AtomicInteger pending = new AtomicInteger();
    private final Map<Path, Candidate> candidates = new ConcurrentHashMap<>();
    private final Map<Path, String> skipped = new ConcurrentHashMap<>();
    private final Map<Path, Path> accessFolders = new ConcurrentHashMap<>();

    ParallelScan(CleanupPolicy policy, Scope requested, Collection<Path> roots, Set<Path> ignored,
                 Instant cutoff, BiConsumer<Integer, Path> progress, int workers) {
        this.policy = policy;
        this.requested = requested;
        this.roots = Set.copyOf(roots);
        this.ignored = Set.copyOf(ignored);
        this.cutoff = cutoff;
        this.progress = progress;
        this.workers = workers;
    }

    Scan run() {
        if (roots.isEmpty()) return new Scan(List.of(), Map.of(), Map.of());
        for (Path root : roots) enqueue(worker -> scanRoot(worker, root));
        var pool = Executors.newFixedThreadPool(workers, Thread.ofPlatform().name("macpurger-scan-", 1).factory());
        try {
            var completed = new ExecutorCompletionService<Void>(pool);
            for (int index = 0; index < workers; index++) {
                int worker = index;
                completed.submit(() -> {
                    processPartitions(worker);
                    return null;
                });
            }
            for (int index = 0; index < workers; index++) completed.take().get();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new CancellationException();
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof RuntimeException error) throw error;
            if (failed.getCause() instanceof Error error) throw error;
            throw new IllegalStateException(failed.getCause());
        } finally {
            pool.shutdownNow();
        }

        List<Candidate> sorted = candidates.values().stream()
            .sorted(Comparator.comparingLong(Candidate::bytes).reversed().thenComparing(Candidate::path))
            .toList();
        return new Scan(sorted, Map.copyOf(skipped), Map.copyOf(accessFolders));
    }

    private void enqueue(IntConsumer job) {
        pending.incrementAndGet();
        queue.add(job);
    }

    private void processPartitions(int worker) throws InterruptedException {
        while (!Thread.currentThread().isInterrupted()) {
            IntConsumer job = queue.take();
            if (job == STOP) return;
            try {
                job.accept(worker);
            } finally {
                if (pending.decrementAndGet() == 0) {
                    for (int index = 0; index < workers; index++) queue.add(STOP);
                }
            }
        }
        throw new InterruptedException();
    }

    private void scanRoot(int worker, Path root) {
        Scope scope = policy.scopeForRoot(requested, root);
        if (CleanupPolicy.isIgnored(root, ignored)) return;
        try {
            if (policy.excludes(root, scope, root) || !root.toRealPath().equals(root)
                || !Files.readAttributes(root, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isDirectory()) {
                skipped.put(root, "excluded");
                return;
            }
            boolean brew = root.equals(policy.homebrew.directory()) && scope == Scope.STANDARD;
            if (brew) progress.accept(worker, root);
            Set<Path> retained = brew ? policy.homebrew.retained(ignored) : Set.of();
            splitDirectory(worker, root, new Partition(root, scope, brew, retained));
        } catch (NoSuchFileException missing) {
            if (scope == Scope.CUSTOM) skipped.put(root, "changed");
        } catch (IOException | SecurityException inaccessible) {
            skipFailure(root, root, inaccessible);
        }
    }

    private void splitDirectory(int worker, Path directory, Partition partition) {
        try {
            progress.accept(worker, directory);
            if (!directory.toRealPath().equals(directory)) return;
            try (var entries = Files.newDirectoryStream(directory)) {
                int initialEntries = workers;
                var batch = new ArrayList<Path>(BATCH_SIZE);
                for (Path path : entries) {
                    if (Thread.currentThread().isInterrupted()) return;
                    if (roots.contains(path)) continue; // Each explicitly selected root owns its subtree.
                    if (initialEntries > 0) {
                        enqueue(nextWorker -> scanEntry(nextWorker, path, partition));
                        initialEntries--;
                        continue;
                    }
                    batch.add(path);
                    if (batch.size() == BATCH_SIZE) {
                        enqueueBatch(batch, partition);
                        batch = new ArrayList<>(BATCH_SIZE);
                    }
                }
                if (!batch.isEmpty()) enqueueBatch(batch, partition);
            }
        } catch (IOException | DirectoryIteratorException | SecurityException inaccessible) {
            Throwable cause = inaccessible instanceof DirectoryIteratorException iterator ? iterator.getCause() : inaccessible;
            skipFailure(directory, directory, cause);
        }
    }

    private void enqueueBatch(List<Path> batch, Partition partition) {
        enqueue(worker -> {
            for (Path path : batch) {
                if (Thread.currentThread().isInterrupted()) return;
                scanEntry(worker, path, partition);
            }
        });
    }

    private void scanEntry(int worker, Path path, Partition partition) {
        if (ignored.contains(path) || partition.retained().contains(path)
            || policy.excludes(path, partition.scope(), partition.root())) return;
        try {
            progress.accept(worker, path);
            var attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attributes.isDirectory()) {
                if (!partition.brew()) enqueue(nextWorker -> splitDirectory(nextWorker, path, partition));
                return;
            }
            var match = policy.classify(path, partition.scope(), attributes, cutoff);
            if (match != CleanupPolicy.Match.SKIP) {
                candidates.put(path, new Candidate(path, partition.root(), partition.scope(), attributes.fileKey(),
                    attributes.size(), attributes.lastModifiedTime(),
                    partition.scope() == requested && match == CleanupPolicy.Match.PRESELECT));
            }
        } catch (IOException | SecurityException inaccessible) {
            skipFailure(path, path.getParent(), inaccessible);
        }
    }
    private void skipFailure(Path path, Path folder, Throwable failure) {
        if (MacAccess.denied(failure)) {
            skipped.put(path, "access");
            accessFolders.put(path, folder);
        } else {
            skipped.put(path, failure instanceof NoSuchFileException ? "changed" : "error");
        }
    }
}
