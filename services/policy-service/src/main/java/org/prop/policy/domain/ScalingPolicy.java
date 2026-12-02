package org.prop.policy.domain;

import java.util.UUID;

public record ScalingPolicy(UUID workloadId, UUID policyId, long version, PolicySettings settings) {
}
