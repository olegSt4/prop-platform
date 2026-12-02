package org.prop.forecasting.integration.http;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import com.fasterxml.jackson.databind.JsonNode;
import org.prop.forecasting.application.ForecastProblem;
import org.prop.forecasting.domain.Forecast.Edge;
import org.prop.forecasting.domain.Forecast.ModelConfig;
import org.prop.forecasting.domain.Forecast.Parameters;
import org.prop.forecasting.domain.Forecast.Topology;
import org.prop.forecasting.domain.Forecast.WorkloadIdentity;
import org.prop.forecasting.domain.MetricSample;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class ForecastInputs {

    private final RestClient infrastructure;
    private final RestClient registry;
    private final RestClient telemetry;

    public ForecastInputs(@Qualifier("infrastructureClient") RestClient infrastructure,
                          @Qualifier("registryClient") RestClient registry,
                          @Qualifier("telemetryClient") RestClient telemetry) {
        this.infrastructure = infrastructure;
        this.registry = registry;
        this.telemetry = telemetry;
    }

    public WorkloadIdentity authorizedWorkload(UUID workloadId) {
        WorkloadResponse response = read(Source.INFRASTRUCTURE, () -> infrastructure.get()
                .uri("/api/v1/workloads/{id}", workloadId).retrieve().body(WorkloadResponse.class));
        WorkloadIdentity identity = mapIdentity(response.identity());
        ReplicaStateResponse state = response.state();
        if (!workloadId.equals(identity.workloadId()) || response.authorized() == null || state == null
                || state.desiredReplicas() == null || state.desiredReplicas() < 0
                || state.readyReplicas() == null || state.readyReplicas() < 0) {
            throw malformed(Source.INFRASTRUCTURE);
        }
        if (!response.authorized()) {
            throw denied();
        }
        return identity;
    }

    public Topology topology(WorkloadIdentity workload) {
        TopologyResponse response = read(Source.INFRASTRUCTURE, () -> infrastructure.get()
                .uri("/api/v1/applications/{id}/topology", workload.applicationId())
                .retrieve().body(TopologyResponse.class));
        if (!workload.applicationId().equals(response.applicationId()) || response.workloads() == null
                || response.edges() == null) {
            throw malformed(Source.INFRASTRUCTURE);
        }
        List<WorkloadIdentity> workloads = response.workloads().stream().map(ForecastInputs::mapIdentity).toList();
        Map<UUID, WorkloadIdentity> identities = new HashMap<>();
        for (WorkloadIdentity entry : workloads) {
            if (!workload.applicationId().equals(entry.applicationId()) || !workload.clusterId().equals(entry.clusterId())
                    || !workload.clusterRef().equals(entry.clusterRef())
                    || identities.putIfAbsent(entry.workloadId(), entry) != null) {
                throw malformed(Source.INFRASTRUCTURE);
            }
        }
        if (!workload.equals(identities.get(workload.workloadId()))) {
            throw malformed(Source.INFRASTRUCTURE);
        }
        List<Edge> edges = response.edges().stream().map(edge -> {
            if (edge == null || !identities.containsKey(edge.sourceWorkloadId())
                    || !identities.containsKey(edge.targetWorkloadId())) {
                throw malformed(Source.INFRASTRUCTURE);
            }
            return new Edge(edge.sourceWorkloadId(), edge.targetWorkloadId());
        }).toList();
        return new Topology(response.applicationId(), workloads, edges);
    }

    public ModelConfig activeModel() {
        ModelResponse response = read(Source.REGISTRY, () -> registry.get().uri("/stub/v1/models/active")
                .retrieve().body(ModelResponse.class));
        ParameterResponse params = response.parameters();
        if (!hasText(response.modelId()) || !hasText(response.version()) || !hasText(response.type()) || params == null
                || !isInt(params.windowSize()) || !isInt(params.forecastHorizonSeconds())) {
            throw ForecastProblem.invalidModel();
        }
        return new ModelConfig(response.modelId(), response.version(), response.type(),
                new Parameters(params.windowSize().intValue(), params.forecastHorizonSeconds().intValue()));
    }

    public List<MetricSample> metrics(WorkloadIdentity workload, int count) {
        WindowResponse response = read(Source.TELEMETRY, () -> telemetry.get().uri(uri -> uri
                .path("/api/v1/metrics/{id}/window")
                .queryParam("clusterRef", "{clusterRef}").queryParam("namespace", "{namespace}")
                .queryParam("deploymentName", "{deploymentName}").queryParam("sampleCount", count)
                .build(workload.workloadId(), workload.clusterRef(), workload.namespace(), workload.deploymentName()))
                .retrieve().body(WindowResponse.class));
        if (!workload.workloadId().equals(response.workloadId())) {
            throw malformed(Source.TELEMETRY);
        }
        if (response.samples() == null) {
            throw ForecastProblem.invalidMetrics("Telemetry returned no metric samples.");
        }
        return response.samples().stream().map(ForecastInputs::mapSample).toList();
    }

    private static <T> T read(Source source, Supplier<T> request) {
        try {
            T result = request.get();
            if (result == null) {
                throw malformed(source);
            }
            return result;
        } catch (RestClientResponseException error) {
            throw switch (error.getStatusCode().value()) {
                case 403 -> source == Source.INFRASTRUCTURE ? denied() : malformed(source);
                case 404 -> source == Source.REGISTRY ? unavailable(source)
                        : new ForecastProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", source.label + " resource was not found.");
                case 422 -> source == Source.TELEMETRY
                        ? ForecastProblem.invalidMetrics("Telemetry rejected the metric window.") : malformed(source);
                case 500, 503 -> unavailable(source);
                case 504 -> timeout(source);
                default -> malformed(source);
            };
        } catch (ResourceAccessException error) {
            if (error.contains(SocketTimeoutException.class) || error.contains(HttpTimeoutException.class)) {
                throw timeout(source);
            }
            throw unavailable(source);
        } catch (RestClientException error) {
            throw malformed(source);
        }
    }

    private static WorkloadIdentity mapIdentity(IdentityResponse identity) {
        if (identity == null || identity.workloadId() == null || identity.clusterId() == null
                || identity.applicationId() == null || !hasText(identity.clusterRef()) || !hasText(identity.namespace())
                || !hasText(identity.deploymentName())) {
            throw malformed(Source.INFRASTRUCTURE);
        }
        return new WorkloadIdentity(identity.workloadId(), identity.clusterId(), identity.applicationId(),
                identity.namespace(), identity.deploymentName(), identity.clusterRef());
    }

    private static MetricSample mapSample(SampleResponse sample) {
        if (sample == null || sample.timestamp() == null || sample.rps() == null || sample.cpuPercent() == null
                || sample.networkBytesPerSecond() == null) {
            throw ForecastProblem.invalidMetrics("Telemetry samples must contain aligned metric values.");
        }
        try {
            return new MetricSample(Instant.parse(sample.timestamp()), sample.rps(), sample.cpuPercent(),
                    sample.networkBytesPerSecond());
        } catch (DateTimeParseException error) {
            throw ForecastProblem.invalidMetrics("Telemetry returned an invalid sample timestamp.");
        }
    }

    private static boolean isInt(JsonNode value) {
        return value != null && value.isIntegralNumber() && value.canConvertToInt();
    }

    private static boolean hasText(String text) {
        return text != null && !text.isBlank();
    }

    private static ForecastProblem denied() {
        return new ForecastProblem(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Access to the registered workload was denied.");
    }

    private static ForecastProblem malformed(Source source) {
        return new ForecastProblem(HttpStatus.BAD_GATEWAY, "DEPENDENCY_ERROR", "Invalid " + source.label + " response.");
    }

    private static ForecastProblem unavailable(Source source) {
        return new ForecastProblem(HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE",
                source.label + " is unavailable.");
    }

    private static ForecastProblem timeout(Source source) {
        return new ForecastProblem(HttpStatus.GATEWAY_TIMEOUT, "DEPENDENCY_TIMEOUT", source.label + " timed out.");
    }

    private enum Source {
        INFRASTRUCTURE("Infrastructure"), REGISTRY("Model Registry"), TELEMETRY("Telemetry");

        private final String label;

        Source(String label) {
            this.label = label;
        }
    }

    private record WorkloadResponse(IdentityResponse identity, Boolean authorized, ReplicaStateResponse state) {
    }

    private record ReplicaStateResponse(Integer desiredReplicas, Integer readyReplicas) {
    }

    private record IdentityResponse(UUID workloadId, UUID clusterId, UUID applicationId, String namespace,
                                    String deploymentName, String clusterRef) {
    }

    private record TopologyResponse(UUID applicationId, List<IdentityResponse> workloads, List<EdgeResponse> edges) {
    }

    private record EdgeResponse(UUID sourceWorkloadId, UUID targetWorkloadId) {
    }

    private record ModelResponse(String modelId, String version, String type, ParameterResponse parameters) {
    }

    private record ParameterResponse(JsonNode windowSize, JsonNode forecastHorizonSeconds) {
    }

    private record WindowResponse(UUID workloadId, List<SampleResponse> samples) {
    }

    private record SampleResponse(String timestamp, Double rps, Double cpuPercent, Double networkBytesPerSecond) {
    }
}
