package ru.mailcloud.web;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class RadioReconnectPolicyTest {
    @Test
    public void usesExponentialBackoffAndCapsAtOneMinute() {
        assertEquals(5_000L, RadioReconnectPolicy.delayMillis(1));
        assertEquals(10_000L, RadioReconnectPolicy.delayMillis(2));
        assertEquals(20_000L, RadioReconnectPolicy.delayMillis(3));
        assertEquals(40_000L, RadioReconnectPolicy.delayMillis(4));
        assertEquals(60_000L, RadioReconnectPolicy.delayMillis(5));
        assertEquals(60_000L, RadioReconnectPolicy.delayMillis(10));
    }

    @Test
    public void handlesInvalidAttemptNumbers() {
        assertEquals(5_000L, RadioReconnectPolicy.delayMillis(0));
        assertEquals(5_000L, RadioReconnectPolicy.delayMillis(-1));
    }
}
