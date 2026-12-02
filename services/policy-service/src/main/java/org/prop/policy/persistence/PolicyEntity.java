package org.prop.policy.persistence;

import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.prop.policy.domain.PolicySettings;
import org.prop.policy.domain.ScalingPolicy;

@Entity
@Table(name = "scaling_policies")
class PolicyEntity {

    @Id
    private UUID id;
    private UUID workloadId;
    private long version;
    private int minReplicas;
    private int maxReplicas;
    private double maxRpsPerReplica;
    private int cooldownSeconds;
    private boolean enabled;

    protected PolicyEntity() {
    }

    PolicyEntity(UUID workloadId, PolicySettings settings) {
        this.id = UUID.randomUUID();
        this.workloadId = workloadId;
        version = 1;
        apply(settings);
    }

    void update(PolicySettings settings) {
        apply(settings);
        version++;
    }

    ScalingPolicy toDomain() {
        return new ScalingPolicy(workloadId, id, version,
                new PolicySettings(minReplicas, maxReplicas, maxRpsPerReplica, cooldownSeconds, enabled));
    }

    private void apply(PolicySettings settings) {
        minReplicas = settings.minReplicas();
        maxReplicas = settings.maxReplicas();
        maxRpsPerReplica = settings.maxRpsPerReplica();
        cooldownSeconds = settings.cooldownSeconds();
        enabled = settings.enabled();
    }
}
