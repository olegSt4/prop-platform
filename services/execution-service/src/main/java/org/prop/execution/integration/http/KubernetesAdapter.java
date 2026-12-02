package org.prop.execution.integration.http;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import jakarta.validation.Validator;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import org.prop.execution.integration.http.ExecutionInputs.DependencyFailure;
import org.prop.execution.integration.http.ExecutionInputs.RejectedInput;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import static org.prop.execution.domain.ExecutionTypes.*;

@Component
public class KubernetesAdapter {

    private static final String DEPLOYMENT = "/stub/v1/clusters/{clusterRef}/deployments/{namespace}/{name}";

    private final RestClient kubernetes;
    private final Validator validator;
    private final Clock clock;

    public KubernetesAdapter(@Qualifier("kubernetesClient") RestClient kubernetes, Validator validator, Clock clock) {
        this.kubernetes = kubernetes;
        this.validator = validator;
        this.clock = clock;
    }

    public ReplicaState read(Identity workload) {
        try {
            Deployment body = kubernetes.get().uri(DEPLOYMENT, workload.clusterRef(), workload.namespace(),
                    workload.deploymentName()).retrieve().body(Deployment.class);
            return map(workload, body);
        } catch (RestClientResponseException error) {
            throw switch (error.getStatusCode().value()) {
                case 403 -> new RejectedInput(Reason.ACCESS_DENIED);
                case 404 -> new RejectedInput(Reason.WORKLOAD_NOT_REGISTERED);
                default -> new DependencyFailure();
            };
        } catch (RestClientException error) {
            throw new DependencyFailure();
        }
    }

    public ReplicaState readWithin(Identity workload, Duration remaining) throws InterruptedException {
        // Limit the whole blocking GET (connect, response and decoding) to the remaining readiness budget.
        // A cancelled GET has no scaling side effect, even if the socket takes longer to close.
        FutureTask<ReplicaState> request = new FutureTask<>(() -> read(workload));
        Thread.ofVirtual().start(request);
        try {
            return request.get(remaining.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException error) {
            throw new DependencyFailure();
        } catch (ExecutionException error) {
            if (error.getCause() instanceof RuntimeException failure) {
                throw failure;
            }
            throw new IllegalStateException("Readiness read failed.", error.getCause());
        } finally {
            request.cancel(true);
        }
    }

    public ReplicaState setTarget(Identity workload, int target, Instant expiresAt) {
        var request = kubernetes.put().uri(DEPLOYMENT + "/replicas", workload.clusterRef(), workload.namespace(),
                workload.deploymentName()).body(new AbsoluteTarget(target));
        if (!clock.instant().isBefore(expiresAt)) {
            throw new MutationFailure(Reason.PLAN_EXPIRED);
        }
        try {
            var response = request.retrieve().toEntity(Deployment.class);
            if (!response.getStatusCode().is2xxSuccessful()) {
                throw new MutationFailure(Reason.SCALING_RESULT_UNKNOWN);
            }
            return map(workload, response.getBody());
        } catch (RestClientResponseException error) {
            int status = error.getStatusCode().value();
            // A synchronous rejection from the stub is definitive. A timeout or server failure can follow a mutation.
            throw new MutationFailure(status >= 400 && status < 500 && status != 408
                    ? Reason.SCALING_REQUEST_FAILED : Reason.SCALING_RESULT_UNKNOWN);
        } catch (ResourceAccessException error) {
            boolean failedToConnect = error.contains(ConnectException.class) || error.contains(NoRouteToHostException.class)
                    || error.contains(UnknownHostException.class);
            throw new MutationFailure(failedToConnect ? Reason.SCALING_REQUEST_FAILED : Reason.SCALING_RESULT_UNKNOWN);
        } catch (RestClientException | DependencyFailure error) {
            throw new MutationFailure(Reason.SCALING_RESULT_UNKNOWN);
        }
    }

    private ReplicaState map(Identity identity, Deployment body) {
        if (body == null || !validator.validate(body).isEmpty() || !identity.namespace().equals(body.namespace())
                || !identity.deploymentName().equals(body.deploymentName())) {
            throw new DependencyFailure();
        }
        return new ReplicaState(body.desiredReplicas(), body.readyReplicas());
    }

    private record AbsoluteTarget(int desiredReplicas) {
    }

    private record Deployment(@NotBlank String namespace, @NotBlank String deploymentName,
                              @NotBlank String applicationName,
                              @NotNull @PositiveOrZero Integer desiredReplicas,
                              @NotNull @PositiveOrZero Integer readyReplicas) {
    }

    public static final class MutationFailure extends RuntimeException {
        private final Reason reason;

        MutationFailure(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }
}
