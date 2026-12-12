package org.company.cleanup;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

public final class MacAccess {
    private MacAccess() {}

    static boolean denied(Throwable failure) {
        if (failure instanceof AccessDeniedException || failure instanceof SecurityException) return true;
        if (failure instanceof FileSystemException fileError) {
            String reason = fileError.getReason();
            return "Operation not permitted".equalsIgnoreCase(reason) || "Permission denied".equalsIgnoreCase(reason);
        }
        return false;
    }

    public static List<Path> folders(Collection<Path> requested) {
        var ordered = requested.stream().distinct()
            .sorted(Comparator.comparingInt(Path::getNameCount).thenComparing(Comparator.naturalOrder())).toList();
        Set<Path> folders = new LinkedHashSet<>();
        for (Path path : ordered) {
            if (!CleanupPolicy.isIgnored(path, folders)) folders.add(path);
        }
        return List.copyOf(folders);
    }

    public static void openSettings() throws IOException, InterruptedException {
        var process = new ProcessBuilder("/usr/bin/open",
            "x-apple.systempreferences:com.apple.preference.security?Privacy_AllFiles").start();
        if (process.waitFor() != 0) throw new IOException("Could not open macOS Privacy & Security");
    }
}
