package ru.mailcloud.web;

import org.junit.Test;

import java.io.IOException;
import java.net.UnknownHostException;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ScreenshotNetworkFailureClassifierTest {
    @Test
    public void recognizesDirectUnknownHostException() {
        assertTrue(ScreenshotNetworkFailureClassifier.isNameResolutionFailure(
                new UnknownHostException("webdav.cloud.mail.ru")));
    }

    @Test
    public void recognizesUnknownHostExceptionInCauseChain() {
        IOException wrapped = new IOException("request failed",
                new IllegalStateException("DNS failed",
                        new UnknownHostException("webdav.cloud.mail.ru")));
        assertTrue(ScreenshotNetworkFailureClassifier.isNameResolutionFailure(wrapped));
    }

    @Test
    public void ignoresOtherNetworkAndHttpFailures() {
        assertFalse(ScreenshotNetworkFailureClassifier.isNameResolutionFailure(
                new IOException("HTTP 500")));
        assertFalse(ScreenshotNetworkFailureClassifier.isNameResolutionFailure(
                new IOException("socket timeout")));
    }

    @Test
    public void handlesNullFailure() {
        assertFalse(ScreenshotNetworkFailureClassifier.isNameResolutionFailure(null));
    }
}
