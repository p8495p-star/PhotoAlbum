package ru.mailcloud.web;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class UploadProgressFormatterTest {
    @Test
    public void calculatesAverageUploadRate() {
        assertEquals(1024L * 1024L,
                UploadProgressFormatter.bytesPerSecond(2L * 1024L * 1024L, 2000L));
    }

    @Test
    public void calculatesRemainingSecondsWithRoundingUp() {
        assertEquals(3L, UploadProgressFormatter.remainingSeconds(700L, 1000L, 100L));
    }

    @Test
    public void returnsUnknownEtaWhenSizeOrSpeedIsUnknown() {
        assertEquals(-1L, UploadProgressFormatter.remainingSeconds(100L, -1L, 10L));
        assertEquals(-1L, UploadProgressFormatter.remainingSeconds(100L, 1000L, 0L));
    }

    @Test
    public void formatsEta() {
        assertEquals("2:05", UploadProgressFormatter.formatEta(125L));
        assertEquals("1:01:01", UploadProgressFormatter.formatEta(3661L));
    }
}
