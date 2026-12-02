package org.prop.policy.persistence;

import java.util.Optional;
import java.util.UUID;

import org.prop.policy.domain.PolicySettings;
import org.prop.policy.domain.ScalingPolicy;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class PolicyStore {

    private final PolicyRepository policies;

    PolicyStore(PolicyRepository policies) {
        this.policies = policies;
    }

    public boolean exists(UUID workloadId) {
        return policies.existsByWorkloadId(workloadId);
    }

    public ScalingPolicy create(UUID workloadId, PolicySettings settings) {
        return policies.saveAndFlush(new PolicyEntity(workloadId, settings)).toDomain();
    }

    public Optional<ScalingPolicy> find(UUID workloadId) {
        return policies.findByWorkloadId(workloadId).map(PolicyEntity::toDomain);
    }

    @Transactional
    public Optional<ScalingPolicy> update(UUID workloadId, PolicySettings settings) {
        return policies.lockByWorkloadId(workloadId).map(policy -> {
            policy.update(settings);
            return policy.toDomain();
        });
    }

    @Transactional
    public boolean delete(UUID workloadId) {
        Optional<PolicyEntity> policy = policies.lockByWorkloadId(workloadId);
        policy.ifPresent(policies::delete);
        return policy.isPresent();
    }
}
