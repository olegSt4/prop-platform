package org.prop.policy.application;

import java.util.UUID;

import org.prop.policy.domain.PolicySettings;
import org.prop.policy.domain.ScalingPolicy;
import org.prop.policy.integration.http.InfrastructureAdapter;
import org.prop.policy.persistence.PolicyStore;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class PolicyService {

    private final PolicyStore store;
    private final InfrastructureAdapter infrastructure;

    public PolicyService(PolicyStore store, InfrastructureAdapter infrastructure) {
        this.store = store;
        this.infrastructure = infrastructure;
    }

    public ScalingPolicy create(UUID workloadId, PolicySettings settings) {
        if (store.exists(workloadId)) {
            throw duplicate();
        }
        infrastructure.requireRegistered(workloadId);
        try {
            return store.create(workloadId, settings);
        } catch (DataIntegrityViolationException exception) {
            if (store.exists(workloadId)) {
                throw duplicate();
            }
            throw exception;
        }
    }

    public ScalingPolicy find(UUID workloadId) {
        return store.find(workloadId).orElseThrow(PolicyService::missing);
    }

    public ScalingPolicy update(UUID workloadId, PolicySettings settings) {
        return store.update(workloadId, settings).orElseThrow(PolicyService::missing);
    }

    public void delete(UUID workloadId) {
        if (!store.delete(workloadId)) {
            throw missing();
        }
    }

    private static ServiceProblem duplicate() {
        return new ServiceProblem(HttpStatus.CONFLICT, "ALREADY_EXISTS", "The workload already has a policy.");
    }

    private static ServiceProblem missing() {
        return new ServiceProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "Policy was not found.");
    }
}
