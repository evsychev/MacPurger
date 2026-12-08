package org.company;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.*;
import org.junit.jupiter.api.io.*;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class CleanerTest {
    public static class WorkspaceTemp implements TempDirFactory {
        @Override public Path createTempDirectory(AnnotatedElementContext element, ExtensionContext test) throws IOException {
            return Files.createTempDirectory(Path.of("target").toRealPath(),"cleanup-test-");
        }
    }

    @TempDir(factory=WorkspaceTemp.class) Path home;
    Cleaner cleaner;
    @BeforeEach void setUp() { cleaner = new Cleaner(home); }

    private Path file(String relative, int days) throws IOException {
        Path file = home.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file,"fixture");
        return Files.setLastModifiedTime(file,FileTime.from(Instant.now().minus(Duration.ofDays(days))));
    }

    @Test void defaultScanIsScopedAndRespectsAgeAndExclusions() throws IOException {
        Path rotated = file("Library/Logs/app.log.1.gz",32);
        Path report = file("Library/Logs/DiagnosticReports/report.ips",35);
        Path ignored = file("Library/Logs/skip.log.2",45);
        file("Library/Logs/current.log",45);
        file("Library/Logs/recent.log.1",2);
        file("Library/Caches/another.app/data",45);
        Path ownCache = file("Library/Caches/com.macpurger.cleaner/item",45);
        file("Downloads/image.dmg",45);
        Files.createSymbolicLink(home.resolve("Library/Logs/alias.log.1"),rotated);
        var scan = cleaner.scan(Cleaner.Scope.STANDARD,List.of(),Set.of(ignored),30);
        assertEquals(Set.of(rotated,report,ownCache),Set.copyOf(scan.files().stream().map(Cleaner.Candidate::path).toList()));
        assertTrue(scan.skipped().isEmpty());
    }

    @Test void optInScopesAndOverlappingFolders() throws IOException {
        Path installer = file("Downloads/example.dmg",40);
        file("Downloads/notes.txt",100);
        Path temporary = file("Projects/build/item.tmp",40);
        file("Projects/build/final.txt",40);
        file("Library/Application Support/keep.tmp",40);
        assertEquals(installer,cleaner.scan(Cleaner.Scope.DOWNLOADS,List.of(),Set.of(),30).files().getFirst().path());
        var scan = cleaner.scan(Cleaner.Scope.CUSTOM,List.of(home,home.resolve("Projects")),Set.of(),30);
        assertEquals(List.of(temporary),scan.files().stream().map(Cleaner.Candidate::path).toList());
    }

    @Test void cleanupRechecksSelectionAndIdentity() throws IOException {
        Path path=file(".Trash/item.txt",0);
        var roots=cleaner.roots(Cleaner.Scope.TRASH,List.of());
        var selected=cleaner.scan(Cleaner.Scope.TRASH,List.of(),Set.of(),30).files();
        assertTrue(cleaner.remove(selected,Set.of(path),roots,30).removed().isEmpty());
        assertTrue(cleaner.remove(selected,Set.of(),List.of(),30).removed().isEmpty());
        Files.writeString(path,"changed contents");
        assertEquals("changed",cleaner.remove(selected,Set.of(),roots,30).skipped().get(path));
        assertTrue(Files.exists(path));
        var refreshed=cleaner.scan(Cleaner.Scope.TRASH,List.of(),Set.of(),30).files();
        assertEquals(Set.of(path),cleaner.remove(refreshed,Set.of(),roots,30).removed());
        assertFalse(Files.exists(path));
    }

    @Test void replacedParentMustNotRedirectCleanup() throws IOException {
        file(".Trash/nested/keep",0);
        var scan=cleaner.scan(Cleaner.Scope.TRASH,List.of(),Set.of(),30);
        Files.move(home.resolve(".Trash/nested"),home.resolve("outside"));
        Files.createSymbolicLink(home.resolve(".Trash/nested"),home.resolve("outside"));
        var result=cleaner.remove(scan.files(),Set.of(),List.of(home.resolve(".Trash")),30);
        assertTrue(result.removed().isEmpty());
        assertTrue(Files.exists(home.resolve("outside/keep")));
    }

    @Test void preferencesAndIgnoredPathsSurviveRestart() throws IOException {
        Path config=home.resolve("app/settings.properties");
        var defaults=Settings.load(config);
        assertTrue(defaults.dark()); assertEquals("en",defaults.language());
        var next=new Settings("ru",false,90,List.of(home.resolve("Папка")),Set.of(home.resolve("ignore test")));
        next.save(config);
        assertEquals(next,Settings.load(config));
    }
}
