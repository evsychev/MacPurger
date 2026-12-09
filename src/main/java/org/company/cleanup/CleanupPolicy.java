package org.company.cleanup;

import org.apache.commons.io.FilenameUtils;
import org.company.cleanup.Cleaner.Scope;

import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

final class CleanupPolicy {
    private static final Pattern ROTATED_LOG = Pattern.compile(".+\\.log\\.(?:[0-9]+(?:\\.gz)?|gz)");

    private static final Pattern DATED_LOG = Pattern.compile(
        ".+\\.(?:(\\d{4}-\\d{1,2}-\\d{1,2})\\.log|log\\.(\\d{4}-\\d{1,2}-\\d{1,2}))\\.gz");

    enum Match { SKIP, PRESELECT, REVIEW }

    final HomebrewDownloads homebrew;
    private final Path logs;
    private final Path diagnostics;
    private final Path caches;
    private final Path appCache;
    private final Path downloads;
    private final Path trash;
    private final List<Path> protectedDirectories;

    CleanupPolicy(Path home) {
        this(home, new HomebrewDownloads(home));
    }

    CleanupPolicy(Path home, HomebrewDownloads homebrew) {
        this.homebrew = homebrew;
        Path library = home.toAbsolutePath().normalize().resolve("Library");
        logs = library.resolve("Logs");
        diagnostics = logs.resolve("DiagnosticReports");
        caches = library.resolve("Caches");
        appCache = caches.resolve("com.macpurger.cleaner");
        downloads = library.resolveSibling("Downloads");
        trash = library.resolveSibling(".Trash");
        protectedDirectories = List.of(
            library.resolve("Application Support"), library.resolve("Containers"),
            library.resolve("Group Containers"), library.resolve("Developer/Xcode/Archives"),
            library.resolve("Developer/CoreSimulator"), Path.of("/private/var/folders"),
            Path.of("/System"), Path.of("/Library"), Path.of("/usr"), Path.of("/bin"),
            Path.of("/sbin"), Path.of("/Applications"));
    }

    List<Path> roots(Scope scope, Collection<Path> folders) {
        return switch (scope) {
            case STANDARD -> List.of(appCache, logs, homebrew.directory(), downloads, trash);
            case DOWNLOADS -> List.of(downloads);
            case TRASH -> List.of(trash);
            case CUSTOM -> List.copyOf(folders);
        };
    }

    Scope scopeForRoot(Scope requested, Path root) {
        if (requested != Scope.STANDARD) return requested;
        if (root.equals(downloads)) return Scope.DOWNLOADS;
        if (root.equals(trash)) return Scope.TRASH;
        return Scope.STANDARD;
    }

    boolean allowsRoot(Scope scope, Path root, Set<Path> allowedRoots) {
        return allowedRoots.contains(root) && scopeForRoot(scope, root) == scope
            && (scope == Scope.CUSTOM || roots(scope, List.of()).contains(root));
    }

    static boolean isIgnored(Path path, Set<Path> ignored) {
        if (ignored.isEmpty()) return false;
        for (Path ancestor = path; ancestor != null; ancestor = ancestor.getParent()) {
            if (ignored.contains(ancestor)) return true;
        }
        return false;
    }

    boolean excludes(Path path, Scope scope, Path scanRoot) {
        if (scope != Scope.TRASH && path.startsWith(trash)) return true;
        if (protectedDirectories.stream().anyMatch(path::startsWith)) return true;
        if (scope == Scope.CUSTOM) {
            // Enter Caches itself to reach the application's own cache only.
            if (path.startsWith(caches) && !path.equals(caches) && !path.startsWith(appCache)) return true;
            if (path.startsWith(downloads) && !scanRoot.startsWith(downloads)) return true;
        }
        for (Path component : path) {
            String name = component.toString().toLowerCase(Locale.ROOT);
            if (name.equals(".git") || name.endsWith(".app") || name.endsWith(".photoslibrary")
                || name.endsWith(".backupbundle") || name.endsWith(".sparsebundle")) return true;
        }
        return false;
    }

    Match classify(Path path, Scope scope, BasicFileAttributes attributes, Instant cutoff) {
        if (!attributes.isRegularFile() || attributes.fileKey() == null) return Match.SKIP;
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (scope == Scope.TRASH) {
            return path.startsWith(trash) && !name.equals(".ds_store") ? Match.PRESELECT : Match.SKIP;
        }
        if (attributes.lastModifiedTime().toInstant().isAfter(cutoff)) return Match.SKIP;
        if (scope == Scope.DOWNLOADS) {
            return path.startsWith(downloads) && FilenameUtils.isExtension(name, "zip", "dmg", "pkg")
                ? Match.PRESELECT : Match.SKIP;
        }
        if (path.startsWith(homebrew.directory())) {
            return scope == Scope.STANDARD && homebrew.isDownload(path) ? Match.REVIEW : Match.SKIP;
        }
        if (path.startsWith(appCache)) return Match.PRESELECT;
        if (path.startsWith(diagnostics)) {
            if (FilenameUtils.isExtension(name, "ips", "crash")) return Match.PRESELECT;
            return FilenameUtils.isExtension(name, "spin", "diag", "dpsub") ? Match.REVIEW : Match.SKIP;
        }
        // Check dated names first: the generic *.log.gz rule also matches invalid dates.
        var dated = DATED_LOG.matcher(name);
        if (dated.matches()) {
            if (!path.startsWith(logs)) return Match.SKIP;
            String value = dated.group(1) != null ? dated.group(1) : dated.group(2);
            try {
                LocalDate date = LocalDate.parse(value);
                return date.isAfter(cutoff.atZone(ZoneId.systemDefault()).toLocalDate()) ? Match.SKIP : Match.REVIEW;
            } catch (DateTimeParseException invalidDate) {
                return Match.SKIP;
            }
        }
        if (ROTATED_LOG.matcher(name).matches() && (scope == Scope.CUSTOM || path.startsWith(logs))) {
            return Match.PRESELECT;
        }
        return scope == Scope.CUSTOM && FilenameUtils.isExtension(name, "tmp", "part") ? Match.PRESELECT : Match.SKIP;
    }
}
