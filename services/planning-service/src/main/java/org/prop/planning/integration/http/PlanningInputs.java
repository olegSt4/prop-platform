package org.prop.planning.integration.http;

import java.util.UUID;
import java.util.function.Supplier;

import jakarta.validation.Validator;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import static org.prop.planning.domain.PlanningTypes.*;

@Component
public class PlanningInputs {

    private final RestClient infrastructure;
    private final RestClient policies;
    private final Validator validator;

    public PlanningInputs(@Qualifier("infrastructureClient") RestClient infrastructure,
                          @Qualifier("policyClient") RestClient policies, Validator validator) {
        this.infrastructure = infrastructure;
        this.policies = policies;
        this.validator = validator;
    }

    public Workload workload(UUID id) {
        return read("Infrastructure workload", Reason.WORKLOAD_NOT_REGISTERED, () -> infrastructure.get()
                .uri("/api/v1/workloads/{id}", id).retrieve().body(Workload.class));
    }

    public Topology topology(UUID id) {
        Topology topology = read("Infrastructure topology", Reason.WORKLOAD_NOT_REGISTERED, () -> infrastructure.get()
                .uri("/api/v1/applications/{id}/topology", id).retrieve().body(Topology.class));
        if (!topology.identitiesAreConsistent()) {
            throw new DependencyFailure("Infrastructure returned inconsistent topology.");
        }
        return topology;
    }

    public Policy policy(UUID workloadId) {
        Policy policy = read("Policy", Reason.POLICY_NOT_FOUND, () -> policies.get()
                .uri("/api/v1/policies/{id}", workloadId).retrieve().body(Policy.class));
        if (!workloadId.equals(policy.workloadId())) {
            throw new DependencyFailure("Policy returned a different workload identity.");
        }
        return policy;
    }

    private <T> T read(String source, Reason missing, Supplier<T> request) {
        try {
            T result = request.get();
            if (result == null || !validator.validate(result).isEmpty()) {
                throw new DependencyFailure(source + " returned an invalid response.");
            }
            return result;
        } catch (RestClientResponseException error) {
            if (error.getStatusCode().value() == 404) {
                throw new RejectedInput(missing);
            }
            if (missing == Reason.WORKLOAD_NOT_REGISTERED && error.getStatusCode().value() == 403) {
                throw new RejectedInput(Reason.ACCESS_DENIED);
            }
            throw new DependencyFailure(source + " request failed with HTTP " + error.getStatusCode().value() + ".");
        } catch (RestClientException error) {
            throw new DependencyFailure(source + " request failed.");
        }
    }

    public static final class RejectedInput extends RuntimeException {
        private final Reason reason;

        RejectedInput(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    private static final class DependencyFailure extends RuntimeException {
        DependencyFailure(String message) {
            super(message);
        }
    }
}
