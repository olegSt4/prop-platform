package org.prop.forecasting;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpServer;
import org.prop.forecasting.domain.Forecast;
import org.prop.forecasting.domain.Forecast.Edge;
import org.prop.forecasting.domain.Forecast.ModelConfig;
import org.prop.forecasting.domain.Forecast.Parameters;
import org.prop.forecasting.domain.Forecast.Prediction;
import org.prop.forecasting.domain.Forecast.Topology;
import org.prop.forecasting.domain.Forecast.WorkloadIdentity;
import org.springframework.test.context.DynamicPropertyRegistry;

public final class ForecastUpstreams implements AutoCloseable {

    public static final UUID WORKLOAD = UUID.fromString("21b5e33e-b2d3-443b-ab9e-ad7d3e8c8353");
    public static final UUID OTHER_WORKLOAD = UUID.fromString("1fa0b02d-4a60-4993-8b22-34d1c4a17bad");
    public static final UUID CLUSTER = UUID.fromString("755b2326-2ecf-4e16-b7c3-f2ef23995d8f");
    public static final UUID APPLICATION = UUID.fromString("0daa38b3-f379-44d3-b050-88198ff3f885");
    public static final Instant NOW = Instant.parse("2026-01-01T00:05:00Z");
    public static final String FORECAST_PATH = "/api/v1/forecasts/generate";
    public static final String WORKLOAD_PATH = "/api/v1/workloads/" + WORKLOAD;
    public static final String TOPOLOGY_PATH = "/api/v1/applications/" + APPLICATION + "/topology";
    public static final String MODEL_PATH = "/stub/v1/models/active";
    public static final String METRICS_PATH = "/api/v1/metrics/" + WORKLOAD + "/window";
    public static final String METRICS_QUERY = "clusterRef=demo-cluster&namespace=shop&deploymentName=order-service&sampleCount=5";

    public static final String REQUEST = "{\"workloadId\":\"" + WORKLOAD + "\"}";

    private final HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    public volatile Reply workload;
    public volatile Reply topology;
    public volatile Reply model;
    public volatile Reply metrics;

    public ForecastUpstreams() {
        reset();
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                try (exchange) {
                    requests.add(exchange.getRequestURI().toString());
                    Reply reply = switch (exchange.getRequestURI().getPath()) {
                        case String path when path.equals(WORKLOAD_PATH) -> workload;
                        case String path when path.equals(TOPOLOGY_PATH) -> topology;
                        case MODEL_PATH -> model;
                        case String path when path.equals(METRICS_PATH) -> metrics;
                        default -> new Reply(404, "{}");
                    };
                    byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(reply.status(), body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            server.start();
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
    }

    public void reset() {
        requests.clear();
        workload = workload(true);
        topology = new Reply(200, """
                {"applicationId":"%s","workloads":[%s,%s],
                "edges":[{"sourceWorkloadId":"%s","targetWorkloadId":"%s"}]}
                """.formatted(APPLICATION, identity(WORKLOAD, "order-service"), identity(OTHER_WORKLOAD, "payment-service"),
                WORKLOAD, OTHER_WORKLOAD));
        model = model("LINEAR_TREND", "5", "60");
        metrics = metrics(NOW.minusSeconds(10));
    }

    public List<String> requests() {
        return List.copyOf(requests);
    }

    public void properties(DynamicPropertyRegistry registry) {
        registry.add("prop.infrastructure.base-url", this::baseUrl);
        registry.add("prop.model-registry.base-url", this::baseUrl);
        registry.add("prop.telemetry.base-url", this::baseUrl);
    }

    public static Reply workload(boolean authorized) {
        return new Reply(200, """
                {"identity":%s,"authorized":%s,"state":{"desiredReplicas":2,"readyReplicas":2}}
                """.formatted(identity(WORKLOAD, "order-service"), authorized));
    }

    public static Reply model(String type, String window, String horizon) {
        return new Reply(200, """
                {"modelId":"linear-trend-model","version":"1.0.0","type":"%s",
                "parameters":{"windowSize":%s,"forecastHorizonSeconds":%s}}
                """.formatted(type, window, horizon));
    }

    public static Reply metrics(Instant latest) {
        return new Reply(200, """
                {"workloadId":"%s","samples":[%s,%s,%s,%s,%s]}
                """.formatted(WORKLOAD, sample(latest.minusSeconds(240), 120), sample(latest.minusSeconds(180), 150),
                sample(latest.minusSeconds(120), 180), sample(latest.minusSeconds(60), 210), sample(latest, 240)));
    }

    public static Forecast eventPayload() {
        WorkloadIdentity workload = new WorkloadIdentity(WORKLOAD, CLUSTER, APPLICATION, "shop",
                "order-service", "demo-cluster");
        return new Forecast(UUID.randomUUID(), UUID.randomUUID(), workload,
                new ModelConfig("linear-trend-model", "1.0.0", "LINEAR_TREND", new Parameters(5, 60)),
                new Topology(APPLICATION, List.of(workload), List.<Edge>of()), NOW.minusSeconds(240), NOW,
                new Prediction(270, 50, 1000), NOW, NOW.plusSeconds(60), NOW.plusSeconds(60));
    }

    private static String sample(Instant timestamp, int rps) {
        return """
                {"timestamp":"%s","rps":%s,"cpuPercent":50,"networkBytesPerSecond":1000}
                """.formatted(timestamp, rps);
    }

    private static String identity(UUID id, String deployment) {
        return """
                {"workloadId":"%s","clusterId":"%s","applicationId":"%s","clusterRef":"demo-cluster",
                "namespace":"shop","deploymentName":"%s"}
                """.formatted(id, CLUSTER, APPLICATION, deployment);
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    public record Reply(int status, String body) {
    }
}
