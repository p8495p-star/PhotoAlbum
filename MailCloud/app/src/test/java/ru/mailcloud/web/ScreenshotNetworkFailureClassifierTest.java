package ru.mailcloud.web;

import org.junit.Test;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ScreenshotNetworkFailureClassifierTest {
    @Test
    public void recognizesDirectMissingWebDavResource() {
        assertTrue(ScreenshotNetworkFailureClassifier.isResourceMissingFailure(
                new WebDavClient.RemoteResourceNotFoundException("https://example.test/missing.jpg")));
    }

    @Test
    public void recognizesMissingWebDavResourceInCauseChain() {
        IOException wrapped = new IOException("request failed",
                new IllegalStateException("resource disappeared",
                        new WebDavClient.RemoteResourceNotFoundException("https://example.test/missing.jpg")));
        assertTrue(ScreenshotNetworkFailureClassifier.isResourceMissingFailure(wrapped));
    }

    @Test
    public void doesNotTreatOtherIoFailuresAsMissingResources() {
        assertFalse(ScreenshotNetworkFailureClassifier.isResourceMissingFailure(
                new IOException("HTTP 500")));
        assertFalse(ScreenshotNetworkFailureClassifier.isResourceMissingFailure(null));
    }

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
    public void recognizesSocketDisconnectAsTransportFailure() {
        assertTrue(ScreenshotNetworkFailureClassifier.isTransportUnavailableFailure(
                new java.net.SocketException("Software caused connection abort")));
    }

    @Test
    public void recognizesWrappedSocketTimeoutAsTransportFailure() {
        assertTrue(ScreenshotNetworkFailureClassifier.isTransportUnavailableFailure(
                new IOException("request failed",
                        new java.net.SocketTimeoutException("timed out"))));
    }

    @Test
    public void doesNotTreatHttpServerFailureAsTransportFailure() {
        assertFalse(ScreenshotNetworkFailureClassifier.isTransportUnavailableFailure(
                new IOException("HTTP 503")));
    }

    @Test
    public void handlesNullTransportFailure() {
        assertFalse(ScreenshotNetworkFailureClassifier.isTransportUnavailableFailure(null));
    }

    @Test
    public void recognizesExplicitWorkerCancellation() {
        assertTrue(ScreenshotNetworkFailureClassifier.isExpectedCancellation(
                new InterruptedIOException("Фоновая задача остановлена."), false));
        assertTrue(ScreenshotNetworkFailureClassifier.isExpectedCancellation(
                new InterruptedIOException("Загрузка метаданных отменена."), false));
    }

    @Test
    public void recognizesInterruptedThumbnailRequest() {
        assertTrue(ScreenshotNetworkFailureClassifier.isExpectedCancellation(
                new InterruptedIOException("Загрузка метаданных прервана."), true));
    }

    @Test
    public void keepsRealSocketTimeoutAsError() {
        assertFalse(ScreenshotNetworkFailureClassifier.isExpectedCancellation(
                new SocketTimeoutException("timeout"), false));
    }

    @Test
    public void detectsWrappedExplicitCancellation() {
        IOException wrapped = new IOException("cancelled",
                new InterruptedIOException("Фоновая задача остановлена."));
        assertTrue(ScreenshotNetworkFailureClassifier.isExpectedCancellation(wrapped, false));
    }

    @Test
    public void handlesNullFailure() {
        assertFalse(ScreenshotNetworkFailureClassifier.isNameResolutionFailure(null));
    }
}
