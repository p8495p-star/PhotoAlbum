package ru.mailcloud.web;

/**
 * Prevents background media-metadata enrichment from retrying every queued file
 * while WebDAV transport is unavailable. A validated connectivity transition
 * opens the gate immediately; otherwise it permits one probe after the cooldown.
 */
final class MediaMetadataRetryGate {
    private final long cooldownMs;
    private long blockedUntilMs;
    private boolean hasObservedNetworkState;
    private boolean lastNetworkValidated;

    MediaMetadataRetryGate(long cooldownMs) {
        if (cooldownMs <= 0L) {
            throw new IllegalArgumentException("Cooldown must be positive.");
        }
        this.cooldownMs = cooldownMs;
    }

    synchronized boolean shouldAttempt(long nowMs, boolean networkValidated) {
        if (hasObservedNetworkState && !lastNetworkValidated && networkValidated) {
            blockedUntilMs = 0L;
        }
        hasObservedNetworkState = true;
        lastNetworkValidated = networkValidated;
        return nowMs >= blockedUntilMs;
    }

    /**
     * Returns true only when this call starts a new cooldown window and should
     * write the single diagnostic for that outage window.
     */
    synchronized boolean recordTransportFailure(long nowMs) {
        if (nowMs < blockedUntilMs) return false;
        blockedUntilMs = nowMs + cooldownMs;
        return true;
    }

    synchronized long remainingCooldownMs(long nowMs) {
        return Math.max(0L, blockedUntilMs - nowMs);
    }
}
