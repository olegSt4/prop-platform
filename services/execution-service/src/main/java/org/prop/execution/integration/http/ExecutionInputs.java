package org.prop.execution.integration.http;

import java.util.UUID;
import java.util.function.Supplier;

import jakarta.validation.Validator;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import static org.prop.execution.domain.ExecutionTypes.*;

@Component
public class ExecutionInputs {

    private final RestClient infrastructure;
    private final RestClient policies;
    private final Validator validator;

    public ExecutionInputs(@Qualifier("infrastructureClient") RestClient infrastructure,
                           @Qualifier("policyClient") RestClient policies, Validator validator) {
        this.infrastructure = infrastructure;
        this.policies = policies;
        this.validator = validator;
    }

    public Workload workload(UUID workloadId) {
        return read(() -> infrastructure.get().uri("/api/v1/workloads/{id}", workloadId)
                .retrieve().body(Workload.class), Reason.WORKLOAD_NOT_REGISTERED);
    }

    public Policy policy(UUID workloadId) {
        return read(() -> policies.get().uri("/api/v1/policies/{id}", workloadId)
                .retrieve().body(Policy.class), Reason.POLICY_NOT_FOUND);
    }

    private <T> T read(Supplier<T> request, Reason missing) {
        try {
            T response = request.get();
            if (response == null || !validator.validate(response).isEmpty()) {
                throw new DependencyFailure();
            }
            return response;
        } catch (RestClientResponseException error) {
            if (error.getStatusCode().value() == 404) {
                throw new RejectedInput(missing);
            }
            if (missing == Reason.WORKLOAD_NOT_REGISTERED && error.getStatusCode().value() == 403) {
                throw new RejectedInput(Reason.ACCESS_DENIED);
            }
            throw new DependencyFailure();
        } catch (RestClientException error) {
            throw new DependencyFailure();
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

    public static final class DependencyFailure extends RuntimeException {
        public DependencyFailure() {
            super("An execution dependency did not provide a usable response.");
        }
    }
}
