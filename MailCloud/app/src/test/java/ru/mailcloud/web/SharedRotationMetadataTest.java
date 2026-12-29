package ru.mailcloud.web;

import org.junit.Test;

import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class SharedRotationMetadataTest {
    private static final String ROOT = "https://webdav.cloud.mail.ru/";

    @Test
    public void normalizesQuarterTurnsIncludingNegativeAngles() {
        assertEquals(0, SharedRotationMetadata.normalizeDegrees(360));
        assertEquals(90, SharedRotationMetadata.normalizeDegrees(450));
        assertEquals(270, SharedRotationMetadata.normalizeDegrees(-90));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsAnglesThatAreNotQuarterTurns() {
        SharedRotationMetadata.normalizeDegrees(45);
    }

    @Test
    public void parsesSharedRotationAndExplicitZeroReset() {
        assertEquals(Integer.valueOf(90), SharedRotationMetadata.parseDegrees("90\n"));
        assertEquals(Integer.valueOf(0), SharedRotationMetadata.parseDegrees("0"));
        assertEquals(Integer.valueOf(270), SharedRotationMetadata.parseDegrees("-90"));
    }

    @Test
    public void ignoresInvalidSharedRotationText() {
        assertNull(SharedRotationMetadata.parseDegrees("landscape"));
        assertNull(SharedRotationMetadata.parseDegrees(""));
        assertNull(SharedRotationMetadata.parseDegrees("45"));
    }

    @Test
    public void derivesHiddenSidecarBesideTheOriginalPhoto() throws Exception {
        assertEquals(ROOT + "Phone%20Photos/.IMG_001.jpg"
                        + SharedRotationMetadata.SIDECAR_SUFFIX,
                SharedRotationMetadata.sidecarUrl(
                        ROOT + "Phone%20Photos/IMG_001.jpg", ROOT));
    }

    @Test
    public void rejectsSidecarsOutsideTheConfiguredCloudRoot() {
        try {
            SharedRotationMetadata.sidecarUrl("https://example.com/IMG_001.jpg", ROOT);
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("вне корня"));
            return;
        }
        throw new AssertionError("Expected IOException for an external URL");
    }
}
