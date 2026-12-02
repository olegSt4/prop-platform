package org.prop.policy.api;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.prop.policy.application.PolicyService;
import org.prop.policy.application.ServiceProblem;
import org.prop.policy.domain.PolicySettings;
import org.prop.policy.domain.ScalingPolicy;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/policies")
class PolicyController {

    private final PolicyService service;

    PolicyController(PolicyService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Policy create(@Valid @RequestBody CreatePolicy input) {
        return Policy.from(service.create(input.workloadId(), input.settings().toDomain()));
    }

    @GetMapping("/{workloadId}")
    Policy find(@PathVariable UUID workloadId) {
        return Policy.from(service.find(workloadId));
    }

    @PutMapping("/{workloadId}")
    Policy update(@PathVariable UUID workloadId, @Valid @RequestBody Settings input) {
        return Policy.from(service.update(workloadId, input.toDomain()));
    }

    @DeleteMapping("/{workloadId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID workloadId) {
        service.delete(workloadId);
    }

    record CreatePolicy(@NotNull UUID workloadId, @Valid @NotNull Settings settings) {
    }

    record Settings(@NotNull Integer minReplicas, @NotNull Integer maxReplicas, @NotNull Double maxRpsPerReplica,
                    @NotNull Integer cooldownSeconds, @NotNull Boolean enabled) {
        PolicySettings toDomain() {
            try {
                return new PolicySettings(minReplicas, maxReplicas, maxRpsPerReplica, cooldownSeconds, enabled);
            } catch (IllegalArgumentException error) {
                throw new ServiceProblem(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_POLICY", error.getMessage());
            }
        }

        static Settings from(PolicySettings settings) {
            return new Settings(settings.minReplicas(), settings.maxReplicas(), settings.maxRpsPerReplica(),
                    settings.cooldownSeconds(), settings.enabled());
        }
    }

    record Policy(UUID workloadId, UUID policyId, long version, Settings settings) {
        static Policy from(ScalingPolicy policy) {
            return new Policy(policy.workloadId(), policy.policyId(), policy.version(), Settings.from(policy.settings()));
        }
    }
}
