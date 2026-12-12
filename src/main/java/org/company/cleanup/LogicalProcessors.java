package org.company.cleanup;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

final class LogicalProcessors {
    static final int COUNT = detect();

    private LogicalProcessors() {}

    private static int detect() {
        Process process = null;
        try {
            process = new ProcessBuilder("/usr/bin/getconf", "_NPROCESSORS_ONLN")
                .redirectErrorStream(true).start();
            if (process.waitFor(2, TimeUnit.SECONDS) && process.exitValue() == 0) {
                try (var output = process.getInputStream()) {
                    int cores = Integer.parseInt(new String(output.readAllBytes(), StandardCharsets.US_ASCII).strip());
                    if (cores > 0) return cores;
                }
            }
        } catch (IOException | NumberFormatException unavailable) {
            // The JVM can report online logical processors if getconf is unavailable.
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
        return Runtime.getRuntime().availableProcessors();
    }
}
