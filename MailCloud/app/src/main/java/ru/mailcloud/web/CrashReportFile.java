package ru.mailcloud.web;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;

/** Small synchronous writer for crash reports; it does not depend on Android APIs. */
final class CrashReportFile {
    private static final long MAX_BYTES = 2L * 1024L * 1024L;

    private CrashReportFile() {
    }

    static void append(File file, String header, Throwable error) throws IOException {
        if (file == null) throw new IOException("Crash log file is null.");
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Cannot create crash log directory.");
        }
        rotateIfNeeded(file);
        try (FileOutputStream stream = new FileOutputStream(file, true);
             BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                     stream, StandardCharsets.UTF_8))) {
            PrintWriter printer = new PrintWriter(writer);
            printer.print(header == null ? "" : header);
            if (error != null) {
                error.printStackTrace(printer);
            } else {
                printer.println("No throwable was supplied.");
            }
            printer.println("========== END CRASH ==========");
            printer.flush();
            if (printer.checkError()) throw new IOException("Failed while writing crash report.");
            // Force bytes to storage before delegating to Android's crash handler.
            stream.getFD().sync();
        }
    }

    static boolean hasReport(File current, File previous) {
        return (current != null && current.isFile() && current.length() > 0L)
                || (previous != null && previous.isFile() && previous.length() > 0L);
    }

    static void copyTo(File previous, File current, OutputStream destination) throws IOException {
        if (destination == null) throw new IOException("Crash report destination is null.");
        try (OutputStream output = destination) {
            if (previous != null && previous.isFile()) copyFile(previous, output);
            if (current != null && current.isFile()) copyFile(current, output);
            output.flush();
        }
    }

    private static void rotateIfNeeded(File file) {
        if (!file.isFile() || file.length() < MAX_BYTES) return;
        File previous = new File(file.getParentFile(), file.getName() + ".1");
        if (previous.exists() && !previous.delete()) return;
        // If the rename cannot be completed, keep the current report intact.
        file.renameTo(previous);
    }

    private static void copyFile(File source, OutputStream destination) throws IOException {
        try (FileInputStream input = new FileInputStream(source)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) destination.write(buffer, 0, count);
        }
    }
}
