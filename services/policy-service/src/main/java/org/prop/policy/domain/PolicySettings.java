package org.prop.policy.domain;

public record PolicySettings(int minReplicas, int maxReplicas, double maxRpsPerReplica,
                             int cooldownSeconds, boolean enabled) {

    public PolicySettings {
        if (minReplicas < 1 || maxReplicas < minReplicas) {
            throw new IllegalArgumentException("Replica limits must satisfy 1 <= minReplicas <= maxReplicas.");
        }
        if (!Double.isFinite(maxRpsPerReplica) || maxRpsPerReplica <= 0) {
            throw new IllegalArgumentException("maxRpsPerReplica must be finite and positive.");
        }
        if (cooldownSeconds < 0) {
            throw new IllegalArgumentException("cooldownSeconds must be nonnegative.");
        }
    }
}
