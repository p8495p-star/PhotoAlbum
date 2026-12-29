package ru.mailcloud.web;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DuplicateDeletionSafetyTest {
    private static final String HASH =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final long MODIFIED = 1700000000000L;

    private WebDavClient.MediaFile item(long size, long modifiedAt) {
        return new WebDavClient.MediaFile(
                "https://webdav.cloud.mail.ru/disk/photo.jpg",
                "photo.jpg", false, size, modifiedAt, 0L);
    }

    private WebDavClient.RemoteMetadata remote(long size, long modifiedAt, String etag) {
        return new WebDavClient.RemoteMetadata(0L, modifiedAt, size, etag);
    }

    @Test
    public void acceptsExactStrongEtagAndSameContentHash() {
        assertTrue(DuplicateDeletionSafety.matchesHashedVersion(
                item(4096L, MODIFIED), HASH, "\"file-v1\"",
                remote(4096L, MODIFIED, "\"file-v1\"")));
    }

    @Test
    public void rejectsChangedEtagEvenWhenSizeAndDateMatch() {
        assertFalse(DuplicateDeletionSafety.matchesHashedVersion(
                item(4096L, MODIFIED), HASH, "\"file-v1\"",
                remote(4096L, MODIFIED, "\"file-v2\"")));
    }

    @Test
    public void rejectsChangedSizeOrModificationTime() {
        assertFalse(DuplicateDeletionSafety.matchesHashedVersion(
                item(4096L, MODIFIED), HASH, "\"file-v1\"",
                remote(8192L, MODIFIED, "\"file-v1\"")));
        assertFalse(DuplicateDeletionSafety.matchesHashedVersion(
                item(4096L, MODIFIED), HASH, "\"file-v1\"",
                remote(4096L, MODIFIED + 1000L, "\"file-v1\"")));
    }

    @Test
    public void rejectsWeakOrMissingEtags() {
        assertFalse(DuplicateDeletionSafety.matchesHashedVersion(
                item(4096L, MODIFIED), HASH, "W/\"weak\"",
                remote(4096L, MODIFIED, "W/\"weak\"")));
        assertFalse(DuplicateDeletionSafety.matchesHashedVersion(
                item(4096L, MODIFIED), HASH, "",
                remote(4096L, MODIFIED, "")));
        assertFalse(DuplicateDeletionSafety.matchesHashedVersion(
                item(4096L, MODIFIED), HASH, DuplicateDeletionSafety.UNSAFE_ETAG_MARKER,
                remote(4096L, MODIFIED, "\"file-v1\"")));
    }

    @Test
    public void rejectsInvalidHashesAndVideos() {
        assertFalse(DuplicateDeletionSafety.matchesHashedVersion(
                item(4096L, MODIFIED), "not-a-sha256", "\"file-v1\"",
                remote(4096L, MODIFIED, "\"file-v1\"")));
        WebDavClient.MediaFile video = new WebDavClient.MediaFile(
                "https://webdav.cloud.mail.ru/disk/movie.mp4",
                "movie.mp4", true, 4096L, MODIFIED, 0L);
        assertFalse(DuplicateDeletionSafety.matchesHashedVersion(
                video, HASH, "\"file-v1\"", remote(4096L, MODIFIED, "\"file-v1\"")));
    }

    @Test
    public void allowsStrongEtagWithoutLastModified() {
        assertTrue(DuplicateDeletionSafety.matchesHashedVersion(
                item(4096L, 0L), HASH, "\"file-v1\"",
                remote(4096L, 0L, "\"file-v1\"")));
    }

    @Test
    public void unsafeCacheMarkerIsNotAReusableEtag() {
        assertFalse(DuplicateDeletionSafety.hasStrongEtag(
                DuplicateDeletionSafety.UNSAFE_ETAG_MARKER));
        assertFalse(DuplicateDeletionSafety.hasStrongEtag("W/\"weak\""));
        assertTrue(DuplicateDeletionSafety.hasStrongEtag("\"strong\""));
    }
}
