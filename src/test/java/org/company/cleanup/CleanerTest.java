package org.company.cleanup;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.AnnotatedElementContext;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.io.TempDirFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.company.cleanup.Cleaner.Candidate;
import org.company.cleanup.Cleaner.Scope;
import static org.junit.jupiter.api.Assertions.*;

class CleanerTest {
    // The macOS default temp directory is in the protected /private/var/folders tree.
    public static class WorkspaceTemp implements TempDirFactory {
        @Override
        public Path createTempDirectory(AnnotatedElementContext element, ExtensionContext test) throws IOException {
            return Files.createTempDirectory(Path.of("target").toRealPath(), "cleanup-test-");
        }
    }

    @TempDir(factory = WorkspaceTemp.class)
    Path home;
    private Cleaner cleaner;

    @BeforeEach
    void setUp() {
        cleaner = new Cleaner(home);
    }

    private Path file(String relative, int days) throws IOException {
        Path file = home.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "fixture");
        return Files.setLastModifiedTime(file, FileTime.from(Instant.now().minus(Duration.ofDays(days))));
    }

    @Test
    void defaultScanIsScopedAndRespectsAgeAndExclusions() throws IOException {
        Path rotated = file("Library/Logs/app.log.1.gz", 32);
        Path report = file("Library/Logs/DiagnosticReports/report.ips", 35);
        Path ignored = file("Library/Logs/skip.log.2", 45);
        file("Library/Logs/current.log", 45);
        file("Library/Logs/recent.log.1", 2);
        file("Library/Caches/another.app/data", 45);
        Path ownCache = file("Library/Caches/com.macpurger.cleaner/item", 45);
        Path image = file("Downloads/image.dmg", 45);
        Files.createSymbolicLink(home.resolve("Library/Logs/alias.log.1"), rotated);

        var scan = cleaner.scan(Scope.STANDARD, List.of(), Set.of(ignored), 30);

        assertEquals(Set.of(rotated, report, ownCache, image), Set.copyOf(scan.files().stream().map(Candidate::path).toList()));
        assertTrue(scan.skipped().isEmpty());
    }

    @Test
    void standardScanIncludesDownloadsAndSkipsTrash() throws IOException {
        Path log = file("Library/Logs/app.log.1", 45);
        Path installer = file("Downloads/nested/archive.zip", 45);
        Path trashed = file(".Trash/nested/document.txt", 1);
        Path ignored = file(".Trash/keep.txt", 40);
        file(".Trash/.DS_Store", 50);
        file("Downloads/recent.pkg", 2);
        file("Downloads/notes.txt", 50);

        var files = cleaner.scan(Scope.STANDARD, List.of(), Set.of(ignored), 30).files();
        assertEquals(2, files.size());
        assertEquals(List.of(log), files.stream().filter(Candidate::preselected).map(Candidate::path).toList());
        assertEquals(List.of(installer), files.stream().filter(f -> f.scope() == Scope.DOWNLOADS).map(Candidate::path).toList());
        assertTrue(cleaner.scan(Scope.CUSTOM, List.of(home.resolve(".Trash")), Set.of(), 30).files().isEmpty());

        var moves = new ArrayList<Path>();
        var removal = new FileRemoval(new CleanupPolicy(home), moves::add);
        var roots = cleaner.roots(Scope.STANDARD, List.of());
        var result = removal.remove(files, Set.of(ignored), roots, Instant.now().minus(Duration.ofDays(30)));
        assertEquals(Set.of(log, installer), Set.copyOf(moves));
        assertEquals(Set.of(log, installer), result.removed());
        assertTrue(Files.exists(trashed));
        assertTrue(Files.exists(ignored));
        assertTrue(result.skipped().isEmpty());
    }

    @Test
    void scanReportsFilesEvenWhenTheyDoNotMatchCleanupRules() throws IOException {
        Path eligible = file("project/nested/cache.tmp", 45);
        Path document = file("project/nested/keep.txt", 45);
        Path ignored = file("project/ignored/private.tmp", 45);
        Path root = home.resolve("project");
        var progress = java.util.concurrent.ConcurrentHashMap.<Path>newKeySet();

        var scan = cleaner.scan(Scope.CUSTOM, List.of(root), Set.of(ignored.getParent()), 30, (worker, path) -> {
            if (path != null && !path.equals(root) && !path.equals(eligible.getParent())) progress.add(path);
        });

        assertEquals(Set.of(eligible, document), Set.copyOf(progress));
        assertEquals(List.of(eligible), scan.files().stream().map(Candidate::path).toList());
    }

    @Test
    void parallelWorkersProcessDisjointBatchesIncludingInOneFlatFolder() throws IOException {
        Path root = home.resolve("project");
        Set<Path> flatFiles = new java.util.HashSet<>();
        for (int i = 0; i < 7; i++) flatFiles.add(file("project/file-" + i + ".tmp", 45));
        Path nested = file("project/site/nested.tmp", 45);
        var visited = new java.util.concurrent.ConcurrentHashMap<Path, Integer>();
        var workers = java.util.concurrent.ConcurrentHashMap.<Integer>newKeySet();
        var barrier = new java.util.concurrent.CountDownLatch(3);

        var scan = new ParallelScan(new CleanupPolicy(home), Scope.CUSTOM, List.of(root, nested.getParent()),
            Set.of(), Instant.now().minus(Duration.ofDays(30)), (worker, path) -> {
                if (path == null || !path.toString().endsWith(".tmp")) return;
                visited.merge(path, 1, Integer::sum);
                if (flatFiles.contains(path) && workers.add(worker)) {
                    barrier.countDown();
                    try {
                        assertTrue(barrier.await(10, java.util.concurrent.TimeUnit.SECONDS));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        fail(interrupted);
                    }
                }
            }, 3).run();

        var expected = new java.util.HashSet<>(flatFiles);
        expected.add(nested);
        assertEquals(3, workers.size());
        assertEquals(expected, visited.keySet());
        assertTrue(visited.values().stream().allMatch(count -> count == 1));
        assertEquals(expected.size(), scan.files().size());
        assertTrue(scan.skipped().isEmpty());
    }

    @Test
    void scanRequestsAccessOnlyForDeniedFoldersAndKeepsOtherResults() throws IOException {
        Path blockedFile = file("project/blocked/nested.tmp", 45);
        Path blocked = blockedFile.getParent();
        Path visible = file("project/visible.tmp", 45);
        Path missing = home.resolve("missing");
        var permissions = Files.getPosixFilePermissions(blocked);
        Files.setPosixFilePermissions(blocked, Set.of());
        try {
            org.junit.jupiter.api.Assumptions.assumeFalse(Files.isReadable(blocked));
            var scan = cleaner.scan(Scope.CUSTOM, List.of(visible.getParent(), missing), Set.of(), 30);
            assertEquals(List.of(visible), scan.files().stream().map(Candidate::path).toList());
            assertEquals("access", scan.skipped().get(blocked));
            assertEquals("changed", scan.skipped().get(missing));
            assertEquals(java.util.Map.of(blocked, blocked), scan.accessFolders());
        } finally {
            Files.setPosixFilePermissions(blocked, permissions);
        }
        var retried = cleaner.scan(Scope.CUSTOM, List.of(visible.getParent()), Set.of(), 30);
        assertEquals(2, retried.files().size());
        assertTrue(retried.accessFolders().isEmpty());
    }

    @Test
    void permissionRequestsCombineRepeatedAndNestedFolders() {
        Path a = home.resolve("projects");
        Path b = home.resolve("downloads");
        assertEquals(List.of(b, a), MacAccess.folders(List.of(a.resolve("nested"), a, b, a)));
        assertTrue(MacAccess.denied(new java.nio.file.FileSystemException("a", null, "Operation not permitted")));
        assertFalse(MacAccess.denied(new IOException("disk error")));
    }

    @Test
    void extraReportsRequireDiagnosticDirectoryAndMinimumAge() throws IOException {
        Path spin = file("Library/Logs/DiagnosticReports/app.SPIN", 40);
        Path diag = file("Library/Logs/DiagnosticReports/nested/app.diag", 40);
        Path sub = file("Library/Logs/DiagnosticReports/app.dpsub", 40);
        file("Library/Logs/DiagnosticReports/recent.spin", 1);
        file("Library/Logs/other/app.diag", 40);
        file("Documents/app.dpsub", 40);

        var files = cleaner.scan(Scope.CUSTOM, List.of(home), Set.of(), 30).files();
        assertEquals(Set.of(spin, diag, sub), Set.copyOf(files.stream().map(Candidate::path).toList()));
        assertTrue(files.stream().noneMatch(Candidate::preselected));
    }

    @Test
    void datedLogsRequireValidOldDateAndOldModificationTime() throws IOException {
        Path first = file("Library/Logs/nested/app.2020-02-29.log.gz", 45);
        Path second = file("Library/Logs/app.log.2021-01-15.GZ", 45);
        Path regular = file("Library/Logs/app.log.gz", 45);
        file("Library/Logs/app.2021-02-29.log.gz", 45);
        file("Library/Logs/app.2021-1-2.log.gz", 45);
        file("Library/Logs/app.log.2021-13-01.gz", 45);
        file("Library/Logs/app.2999-01-01.log.gz", 45);
        file("Library/Logs/app.log.2021-01-01.gz", 2);
        file("Library/Logs/app.2021-01-01.log", 45);
        file("Projects/app.2021-01-01.log.gz", 45);

        var files = cleaner.scan(Scope.STANDARD, List.of(), Set.of(), 30).files();
        assertEquals(Set.of(first, second, regular), Set.copyOf(files.stream().map(Candidate::path).toList()));
        assertEquals(List.of(regular), files.stream().filter(Candidate::preselected).map(Candidate::path).toList());
        assertTrue(cleaner.scan(Scope.CUSTOM, List.of(home.resolve("Projects")), Set.of(), 30).files().isEmpty());
    }

    @Test
    void standardScanOffersOnlyOldCompletedHomebrewDownloads() throws IOException {
        String directory = "Library/Caches/Homebrew/downloads/";
        String prefix = directory + "a".repeat(64) + "--";
        Path orphan = file(prefix + "example.tar.gz", 50);
        Path ignored = file(prefix + "ignored.dmg", 50);
        file(prefix + "partial.incomplete", 50);
        file(prefix + "new.tar.gz", 1);
        file(directory + "unrelated.dmg", 50);
        file(directory + "nested/" + "b".repeat(64) + "--other.dmg", 50);
        file("Library/Caches/Homebrew/api/keep.json", 50);
        Files.createSymbolicLink(home.resolve(prefix + "alias"), orphan);

        var brew = new HomebrewDownloads(home.resolve("Library/Caches/Homebrew"), null);
        var scan = new Cleaner(new CleanupPolicy(home, brew)).scan(Scope.STANDARD, List.of(), Set.of(ignored), 30);
        assertEquals(List.of(orphan), scan.files().stream().map(Candidate::path).toList());
        assertFalse(scan.files().getFirst().preselected());
    }

    @Test
    void homebrewPreviewIsRecheckedAndNeverExecutesCleanup() throws IOException {
        String cache = "Library/Caches/Homebrew/";
        Path archive = file(cache + "downloads/" + "b".repeat(64) + "--tool.tar.gz", 60);
        Path alias = home.resolve(cache + "tool--1.0.tar.gz");
        Files.createSymbolicLink(alias, alias.getParent().relativize(archive));
        Path brew = Files.writeString(home.resolve("brew"), """
            #!/bin/sh
            [ "$*" = "cleanup --dry-run" ] || exit 1
            cat "$0.preview"
            """);
        assertTrue(brew.toFile().setExecutable(true));
        Path plan = home.resolve("brew.preview");
        Files.writeString(plan, "Would remove: " + alias + " (7B)\nWould remove: /opt/homebrew/Cellar/tool/1 (20MB)");
        var policy = new CleanupPolicy(home, new HomebrewDownloads(home.resolve(cache), brew));
        var scanner = new Cleaner(policy);
        var files = scanner.scan(Scope.STANDARD, List.of(), Set.of(), 30).files();
        assertEquals(List.of(archive), files.stream().map(Candidate::path).toList());
        assertTrue(scanner.scan(Scope.STANDARD, List.of(), Set.of(alias), 30).files().isEmpty());

        List<Path> attempted = new ArrayList<>();
        var removal = new FileRemoval(policy, attempted::add);
        var roots = scanner.roots(Scope.STANDARD, List.of());
        Path live = home.resolve(cache + "Cask/live");
        Files.createDirectories(live.getParent());
        Files.createSymbolicLink(live, archive);
        assertTrue(removal.remove(files, Set.of(), roots, Instant.now()).removed().isEmpty());
        assertTrue(attempted.isEmpty());
        Files.writeString(plan, "Would remove: " + alias + " (7B)\nWould remove: " + live + " (7B)");
        assertEquals(Set.of(archive), removal.remove(files, Set.of(), roots, Instant.now()).removed());
        assertEquals(List.of(archive), attempted);
    }

    @Test
    void customScanWalksAllAccessibleBranchesUnderEachSelectedFolder() throws IOException {
        Path top = file("first/top.tmp", 45);
        Path deep = file("first/a/b/c/d/e/deep.part", 45);
        Path sibling = file("first/a/other/.hidden/old.log.2", 45);
        Path second = file("second/one/two/three/item.tmp", 45);
        file("first/a/ignored/nested/skip.tmp", 45);
        Path outside = file("outside/skip.tmp", 45);
        Files.createSymbolicLink(home.resolve("first/a/link"), outside.getParent());

        var roots = List.of(home.resolve("first"), home.resolve("second"));
        var scan = cleaner.scan(Scope.CUSTOM, roots, Set.of(home.resolve("first/a/ignored")), 30);

        var expected = List.of(top, deep, sibling, second).stream().sorted().toList();
        assertEquals(expected, scan.files().stream().map(Candidate::path).sorted().toList());
        assertTrue(scan.skipped().isEmpty());
    }

    @Test
    void broadCustomRootUsesProtectedDirectoriesAndDedicatedDownloadsRules() throws IOException {
        Path installer = file("Downloads/example.DMG", 40);
        file("Downloads/notes.txt", 100);
        Path incomplete = file("Downloads/partial.part", 40);
        Path temp = file("Projects/build/item.tmp", 40);
        Path cache = file("Library/Caches/com.macpurger.cleaner/item", 40);
        file("Library/Caches/another.app.id/item.tmp", 40);
        file("Library/Application Support/keep.tmp", 40);
        file("Projects/build/final.txt", 40);
        file("Projects/.git/keep.tmp", 40);
        file("Projects/Photos.photoslibrary/keep.tmp", 40);

        var downloads = cleaner.scan(Scope.DOWNLOADS, List.of(), Set.of(), 30);
        assertEquals(List.of(installer), downloads.files().stream().map(Candidate::path).toList());

        var broad = cleaner.scan(Scope.CUSTOM, List.of(home, home.resolve("Projects")), Set.of(), 30);
        assertEquals(List.of(cache, temp), broad.files().stream().map(Candidate::path).toList());

        var explicit = cleaner.scan(Scope.CUSTOM, List.of(home, home.resolve("Downloads")), Set.of(), 30);
        Candidate selected = explicit.files().stream().filter(c -> c.path().equals(incomplete)).findFirst().orElseThrow();
        assertEquals(home.resolve("Downloads"), selected.root());
        Candidate broadSelection = new Candidate(incomplete, home, Scope.CUSTOM,
            selected.key(), selected.bytes(), selected.modified(), selected.preselected());
        List<Path> attempted = new ArrayList<>();
        var removal = new FileRemoval(new CleanupPolicy(home), attempted::add);
        var outcome = removal.remove(List.of(broadSelection), Set.of(), List.of(home), Instant.now());
        assertEquals("excluded", outcome.skipped().get(incomplete));
        assertTrue(attempted.isEmpty());
        assertEquals(Set.of(incomplete), removal.remove(List.of(selected), Set.of(), List.of(selected.root()), Instant.now()).removed());
        assertEquals(List.of(incomplete), attempted);
    }

    @Test
    void ignoredDirectoryCoversNestedCustomRootsAndPendingSelections() throws IOException {
        Path oldFile = file("project/build/temp.tmp", 60);
        Path project = home.resolve("project");
        List<Path> roots = List.of(project, oldFile.getParent());
        var selected = cleaner.scan(Scope.CUSTOM, roots, Set.of(), 30).files();
        assertEquals(1, selected.size());
        assertTrue(cleaner.scan(Scope.CUSTOM, roots, Set.of(project), 30).files().isEmpty());

        var removal = new FileRemoval(new CleanupPolicy(home), path -> fail("Ignored path reached Trash"));
        var result = removal.remove(selected, Set.of(project), roots, Instant.now());
        assertEquals("excluded", result.skipped().get(oldFile));
    }

    @Test
    void failedMoveDoesNotPermanentlyDeleteFile() throws IOException {
        Path temp = file("project/build.tmp", 60);
        var roots = List.of(temp.getParent());
        var selected = cleaner.scan(Scope.CUSTOM, roots, Set.of(), 30).files();
        var removal = new FileRemoval(new CleanupPolicy(home), path -> false);

        var result = removal.remove(selected, Set.of(), roots, Instant.now());

        assertEquals("trashFailed", result.skipped().get(temp));
        assertTrue(result.removed().isEmpty());
        assertTrue(Files.exists(temp));
    }

    @Test
    void cleanupRechecksSelectionAndIdentity() throws IOException {
        Path path = file("project/item.tmp", 45);
        var roots = cleaner.roots(Scope.CUSTOM, List.of(home.resolve("project")));
        var selected = cleaner.scan(Scope.CUSTOM, List.of(home.resolve("project")), Set.of(), 30).files();
        assertTrue(cleaner.remove(selected, Set.of(path), roots, 30).removed().isEmpty());
        assertTrue(cleaner.remove(selected, Set.of(), List.of(), 30).removed().isEmpty());

        Files.writeString(path, "changed contents");
        assertEquals("changed", cleaner.remove(selected, Set.of(), roots, 30).skipped().get(path));
        assertTrue(Files.exists(path));

        Files.setLastModifiedTime(path, FileTime.from(Instant.now().minus(Duration.ofDays(45))));
        var refreshed = cleaner.scan(Scope.CUSTOM, roots, Set.of(), 30).files();
        var removal = new FileRemoval(new CleanupPolicy(home), moved -> moved.equals(path));
        assertEquals(Set.of(path), removal.remove(refreshed, Set.of(), roots, Instant.now()).removed());
    }

    @Test
    void replacedParentMustNotRedirectCleanup() throws IOException {
        file("project/nested/keep.tmp", 45);
        var scan = cleaner.scan(Scope.CUSTOM, List.of(home.resolve("project")), Set.of(), 30);
        Files.move(home.resolve("project/nested"), home.resolve("outside"));
        Files.createSymbolicLink(home.resolve("project/nested"), home.resolve("outside"));

        var result = cleaner.remove(scan.files(), Set.of(), List.of(home.resolve("project")), 30);

        assertTrue(result.removed().isEmpty());
        assertTrue(Files.exists(home.resolve("outside/keep.tmp")));
    }

    @Test
    void replacementWithSameSizeAndTimestampKeepsItsOwnIdentity() throws IOException {
        Path original = file("project/item.tmp", 45);
        var selected = cleaner.scan(Scope.CUSTOM, List.of(home.resolve("project")), Set.of(), 30).files();
        Path replacement = file("replacement.txt", 1);
        Files.setLastModifiedTime(replacement, selected.getFirst().modified());
        Files.move(replacement, original, StandardCopyOption.REPLACE_EXISTING);

        var outcome = cleaner.remove(selected, Set.of(), List.of(original.getParent()), 30);

        assertEquals("changed", outcome.skipped().get(original));
        assertTrue(Files.exists(original));
    }
}
