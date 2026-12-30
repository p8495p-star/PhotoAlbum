package ru.mailcloud.web;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class CrashReportFileTest {
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void writesAndPersistsCrashStackTrace() throws Exception {
        File file = new File(temporaryFolder.getRoot(), "logs/mailcloud-crash.log");
        IllegalStateException crash = new IllegalStateException("synthetic-crash-for-test");

        CrashReportFile.append(file, "version=1.0.test\n", crash);

        String saved = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        assertTrue(saved.contains("version=1.0.test"));
        assertTrue(saved.contains("synthetic-crash-for-test"));
        assertTrue(saved.contains("java.lang.IllegalStateException"));
        assertTrue(saved.contains("END CRASH"));
    }

    @Test
    public void exportedCrashReportContainsLatestThrowableWithoutDeletingSource() throws Exception {
        File current = new File(temporaryFolder.getRoot(), "mailcloud-crash.log");
        CrashReportFile.append(current, "version=1.0.66\\n",
                new IllegalStateException("app-crashed-at-startup"));

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        CrashReportFile.copyTo(null, current, output);
        String exported = new String(output.toByteArray(), StandardCharsets.UTF_8);

        assertTrue(exported.contains("version=1.0.66"));
        assertTrue(exported.contains("app-crashed-at-startup"));
        assertTrue(current.isFile());
    }

    @Test
    public void keepsCrashReportAfterExport() throws Exception {
        File current = new File(temporaryFolder.getRoot(), "mailcloud-crash.log");
        File previous = new File(temporaryFolder.getRoot(), "mailcloud-crash.log.1");
        Files.write(previous.toPath(), "older-crash\n".getBytes(StandardCharsets.UTF_8));
        CrashReportFile.append(current, "latest-crash\n", new RuntimeException("latest"));

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        CrashReportFile.copyTo(previous, current, output);
        String saved = new String(output.toByteArray(), StandardCharsets.UTF_8);

        assertTrue(saved.indexOf("older-crash") < saved.indexOf("latest-crash"));
        assertTrue(current.isFile());
        assertTrue(previous.isFile());
        assertEquals(true, CrashReportFile.hasReport(current, previous));
    }
}
