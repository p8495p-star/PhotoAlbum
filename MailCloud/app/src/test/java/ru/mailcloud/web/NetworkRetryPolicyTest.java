package ru.mailcloud.web;

import org.junit.Test;

import java.io.IOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NetworkRetryPolicyTest {
    @Test
    public void recognizesSocketAndDnsFailuresAsTransient() {
        assertTrue(NetworkRetryPolicy.isTransientNetworkFailure(
                new SocketTimeoutException("connect timed out")));
        assertTrue(NetworkRetryPolicy.isTransientNetworkFailure(
                new UnknownHostException("webdav.cloud.mail.ru")));
        assertTrue(NetworkRetryPolicy.isTransientNetworkFailure(
                new SocketException("Software caused connection abort")));
        assertTrue(NetworkRetryPolicy.isTransientNetworkFailure(
                new IOException("Ошибка WebDAV: HTTP 503")));
    }

    @Test
    public void doesNotRetryAuthenticationOrPermanentInputErrors() {
        assertFalse(NetworkRetryPolicy.isTransientNetworkFailure(
                new IOException("Mail.ru отклонил вход. Проверь пароль.")));
        assertFalse(NetworkRetryPolicy.isTransientNetworkFailure(
                new IOException("Файл превышает допустимый размер.")));
        assertFalse(NetworkRetryPolicy.isTransientNetworkFailure(
                new IllegalArgumentException("Invalid path")));
    }

    @Test
    public void usesBoundedExponentialBackoff() {
        assertEquals(15_000L, NetworkRetryPolicy.retryDelayMillis(1));
        assertEquals(30_000L, NetworkRetryPolicy.retryDelayMillis(2));
        assertEquals(60_000L, NetworkRetryPolicy.retryDelayMillis(3));
        assertEquals(120_000L, NetworkRetryPolicy.retryDelayMillis(4));
        assertEquals(120_000L, NetworkRetryPolicy.retryDelayMillis(20));
    }

    @Test
    public void capsConsecutiveRetries() {
        assertEquals(8, NetworkRetryPolicy.MAX_CONSECUTIVE_FAILURES);
    }
}
