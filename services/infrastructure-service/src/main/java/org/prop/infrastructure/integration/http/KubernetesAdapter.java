package org.prop.infrastructure.integration.http;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

import org.prop.infrastructure.application.ServiceProblem;
import org.prop.infrastructure.domain.DiscoveredCluster;
import org.prop.infrastructure.domain.DiscoveredCluster.Deployment;
import org.prop.infrastructure.domain.DiscoveredCluster.Edge;
import org.prop.infrastructure.domain.Registration.Identity;
import org.prop.infrastructure.domain.Registration.ReplicaState;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class KubernetesAdapter {

    private static final String CLUSTER = "/stub/v1/clusters/{clusterRef}";
    private final RestClient client;

    public KubernetesAdapter(RestClient kubernetesClient) {
        this.client = kubernetesClient;
    }

    public DiscoveredCluster discover(String clusterRef) {
        AccessResponse access = read(() -> client.get().uri(CLUSTER + "/access", clusterRef)
                .retrieve().body(AccessResponse.class));
        if (access.authorized() == null) {
            throw malformed();
        }
        if (!access.authorized()) {
            throw denied();
        }

        List<DeploymentResponse> deployments = read(() -> client.get().uri(CLUSTER + "/deployments", clusterRef)
                .retrieve().body(new ParameterizedTypeReference<List<DeploymentResponse>>() {}));
        Set<List<String>> keys = new HashSet<>();
        for (DeploymentResponse deployment : deployments) {
            if (!valid(deployment) || !keys.add(List.of(deployment.namespace(), deployment.deploymentName()))) {
                throw malformed();
            }
        }
        List<Deployment> discovered = deployments.stream().map(deployment ->
                new Deployment(deployment.namespace(), deployment.deploymentName(), deployment.applicationName())).toList();

        TopologyResponse topology = read(() -> client.get().uri(CLUSTER + "/topology", clusterRef)
                .retrieve().body(TopologyResponse.class));
        if (!hasText(topology.applicationName()) || topology.edges() == null) {
            throw malformed();
        }
        List<Edge> edges = topology.edges().stream().map(edge -> {
            if (edge == null) {
                throw malformed();
            }
            return new Edge(resolve(discovered, topology.applicationName(), edge.sourceDeploymentName()),
                    resolve(discovered, topology.applicationName(), edge.targetDeploymentName()));
        }).distinct().toList();
        return new DiscoveredCluster(discovered, topology.applicationName(), edges);
    }

    public ReplicaState currentState(Identity identity) {
        DeploymentResponse deployment = read(() -> client.get()
                .uri(CLUSTER + "/deployments/{namespace}/{name}", identity.clusterRef(),
                        identity.namespace(), identity.deploymentName())
                .retrieve().body(DeploymentResponse.class));
        if (!valid(deployment) || !identity.namespace().equals(deployment.namespace())
                || !identity.deploymentName().equals(deployment.deploymentName())) {
            throw malformed();
        }
        return new ReplicaState(deployment.desiredReplicas(), deployment.readyReplicas());
    }

    private static Deployment resolve(List<Deployment> deployments, String application, String name) {
        List<Deployment> matches = deployments.stream()
                .filter(item -> item.application().equals(application) && Objects.equals(item.name(), name)).toList();
        if (matches.size() != 1) {
            throw malformed();
        }
        return matches.getFirst();
    }

    private static boolean valid(DeploymentResponse deployment) {
        return deployment != null && hasText(deployment.namespace()) && hasText(deployment.deploymentName())
                && hasText(deployment.applicationName()) && deployment.desiredReplicas() != null
                && deployment.readyReplicas() != null && deployment.desiredReplicas() >= 0
                && deployment.readyReplicas() >= 0;
    }

    private static boolean hasText(String text) {
        return text != null && !text.isBlank();
    }

    private static <T> T read(Supplier<T> request) {
        try {
            T value = request.get();
            if (value == null) {
                throw malformed();
            }
            return value;
        } catch (RestClientResponseException error) {
            throw switch (error.getStatusCode().value()) {
                case 403 -> denied();
                case 404 -> new ServiceProblem(HttpStatus.NOT_FOUND, "NOT_FOUND",
                        "The simulated cluster or workload was not found.");
                case 504 -> timeout();
                case 500, 502, 503 -> unavailable();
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
    }

    private static ServiceProblem denied() {
        return new ServiceProblem(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Simulated cluster access was denied.");
    }

    private static ServiceProblem timeout() {
        return new ServiceProblem(HttpStatus.GATEWAY_TIMEOUT, "DEPENDENCY_TIMEOUT", "The Kubernetes stub timed out.");
    }

    private static ServiceProblem unavailable() {
        return new ServiceProblem(HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE",
                "The Kubernetes stub is unavailable.");
    }

    private static ServiceProblem malformed() {
        return new ServiceProblem(HttpStatus.BAD_GATEWAY, "DEPENDENCY_ERROR",
                "The Kubernetes stub returned an invalid response.");
    }

    private record AccessResponse(Boolean authorized) {
    }

    private record DeploymentResponse(String namespace, String deploymentName, String applicationName,
                                      Integer desiredReplicas, Integer readyReplicas) {
    }

    private record TopologyResponse(String applicationName, List<EdgeResponse> edges) {
    }

    private record EdgeResponse(String sourceDeploymentName, String targetDeploymentName) {
    }
}
