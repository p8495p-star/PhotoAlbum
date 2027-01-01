package ru.mailcloud.web;

import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WebDavContentRangeTest {
    @Test public void acceptsValidSuffixRangeEndingAtFileEnd() {
        assertTrue(WebDavClient.isValidMetadataSuffixContentRange("bytes 800-999/1000",1000L,256));
    }
    @Test public void acceptsSmallerTailWindowEndingAtFileEnd() {
        assertTrue(WebDavClient.isValidMetadataSuffixContentRange("bytes 950-999/1000",1000L,256));
    }
    @Test public void rejectsPrefixChunkReturnedForSuffixRequest() {
        assertFalse(WebDavClient.isValidMetadataSuffixContentRange("bytes 0-255/1000",1000L,256));
    }
    @Test public void rejectsRangeWithWrongTotalSize() {
        assertFalse(WebDavClient.isValidMetadataSuffixContentRange("bytes 800-999/1200",1000L,256));
    }
    @Test public void rejectsRangeThatDoesNotReachEndOfFile() {
        assertFalse(WebDavClient.isValidMetadataSuffixContentRange("bytes 700-899/1000",1000L,256));
    }
    @Test public void rejectsRangeLargerThanRequestedBuffer() {
        assertFalse(WebDavClient.isValidMetadataSuffixContentRange("bytes 700-999/1000",1000L,256));
    }
    @Test public void rejectsMalformedAndUnknownLengthHeaders() {
        assertFalse(WebDavClient.isValidMetadataSuffixContentRange("bytes 800-999/*",1000L,256));
        assertFalse(WebDavClient.isValidMetadataSuffixContentRange("invalid",1000L,256));
        assertFalse(WebDavClient.isValidMetadataSuffixContentRange(null,1000L,256));
    }
}
