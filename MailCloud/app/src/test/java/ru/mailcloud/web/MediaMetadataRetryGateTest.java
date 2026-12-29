package ru.mailcloud.web;

import org.junit.Test;

import static org.junit.Assert.*;

public class MediaMetadataRetryGateTest {
    @Test
    public void allowsOneInitialProbeWhenNetworkIsUnavailable() {
        MediaMetadataRetryGate gate = new MediaMetadataRetryGate(600_000L);

        assertTrue(gate.shouldAttempt(1_000L, false));
    }

    @Test
    public void suppressesQueuedRequestsAfterFirstTransportFailure() {
        MediaMetadataRetryGate gate = new MediaMetadataRetryGate(600_000L);

        assertTrue(gate.shouldAttempt(1_000L, false));
        assertTrue(gate.recordTransportFailure(1_100L));

        assertFalse(gate.shouldAttempt(1_101L, false));
        assertFalse(gate.shouldAttempt(300_000L, false));
        assertFalse(gate.recordTransportFailure(300_000L));
        assertEquals(601_100L, gate.remainingCooldownMs(1_100L) + 1_100L);
    }

    @Test
    public void validatedConnectivityTransitionReleasesCooldown() {
        MediaMetadataRetryGate gate = new MediaMetadataRetryGate(600_000L);

        assertTrue(gate.shouldAttempt(1_000L, false));
        assertTrue(gate.recordTransportFailure(1_100L));
        assertFalse(gate.shouldAttempt(2_000L, false));

        assertTrue(gate.shouldAttempt(3_000L, true));
        assertEquals(0L, gate.remainingCooldownMs(3_000L));
    }

    @Test
    public void validatedWifiDoesNotBypassCooldownForHostSpecificDnsFailure() {
        MediaMetadataRetryGate gate = new MediaMetadataRetryGate(600_000L);

        assertTrue(gate.shouldAttempt(1_000L, true));
        assertTrue(gate.recordTransportFailure(1_100L));

        assertFalse(gate.shouldAttempt(2_000L, true));
        assertTrue(gate.shouldAttempt(601_101L, true));
    }

    @Test
    public void cooldownExpiresWhenConnectivityStateDoesNotChange() {
        MediaMetadataRetryGate gate = new MediaMetadataRetryGate(600_000L);

        assertTrue(gate.shouldAttempt(1_000L, false));
        assertTrue(gate.recordTransportFailure(1_100L));

        assertFalse(gate.shouldAttempt(601_099L, false));
        assertTrue(gate.shouldAttempt(601_100L, false));
        assertTrue(gate.recordTransportFailure(601_100L));
    }
}
