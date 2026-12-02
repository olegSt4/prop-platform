package org.prop.policy.integration.http;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.UUID;

import org.prop.policy.application.ServiceProblem;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class InfrastructureAdapter {

    private final RestClient client;

    public InfrastructureAdapter(RestClient infrastructureClient) {
        this.client = infrastructureClient;
    }

    public void requireRegistered(UUID workloadId) {
        WorkloadResponse body;
        try {
            body = client.get().uri("/api/v1/workloads/{id}", workloadId).retrieve().body(WorkloadResponse.class);
        } catch (RestClientResponseException error) {
            throw switch (error.getStatusCode().value()) {
                case 403 -> new ServiceProblem(HttpStatus.FORBIDDEN, "ACCESS_DENIED",
                        "Access to the registered workload was denied.");
                case 404 -> new ServiceProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "Workload was not found.");
                case 502 -> malformed();
                case 504 -> timeout();
                case 500, 503 -> unavailable();
                default -> malformed();
            };
        } catch (ResourceAccessException error) {
            if (error.contains(HttpTimeoutException.class) || error.contains(SocketTimeoutException.class)) {
                throw timeout();
            }
            throw unavailable();
        } catch (RestClientException error) {
            throw malformed();
        }
        if (!valid(body, workloadId)) {
            throw malformed();
        }
    }

    private static boolean valid(WorkloadResponse body, UUID workloadId) {
        if (body == null || body.identity() == null || body.authorized() == null || body.state() == null) {
            return false;
        }
        WorkloadIdentity identity = body.identity();
        ReplicaState state = body.state();
        return workloadId.equals(identity.workloadId()) && identity.clusterId() != null
                && identity.applicationId() != null && hasText(identity.clusterRef()) && hasText(identity.namespace())
                && hasText(identity.deploymentName()) && state.desiredReplicas() != null && state.desiredReplicas() >= 0
                && state.readyReplicas() != null && state.readyReplicas() >= 0;
    }

    private static boolean hasText(String text) {
        return text != null && !text.isBlank();
    }

    private static ServiceProblem malformed() {
        return new ServiceProblem(HttpStatus.BAD_GATEWAY, "DEPENDENCY_ERROR",
                "Infrastructure returned an invalid workload response.");
    }

    private static ServiceProblem unavailable() {
        return new ServiceProblem(HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE",
                "Infrastructure is unavailable.");
    }

    private static ServiceProblem timeout() {
        return new ServiceProblem(HttpStatus.GATEWAY_TIMEOUT, "DEPENDENCY_TIMEOUT", "Infrastructure timed out.");
    }

    private record WorkloadResponse(WorkloadIdentity identity, Boolean authorized, ReplicaState state) {
    }

    private record WorkloadIdentity(UUID workloadId, UUID clusterId, UUID applicationId, String namespace,
                                    String deploymentName, String clusterRef) {
    }

    private record ReplicaState(Integer desiredReplicas, Integer readyReplicas) {
    }
}
