package org.prop.gateway;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayRoutingTest {

    private static final Map<String, HttpServer> UPSTREAMS = createUpstreams();
    private static final String PROBLEM = """
            {"type":"about:blank","status":404,"title":"Not Found","code":"NOT_FOUND","correlationId":null}
            """;

    @LocalServerPort private int port;
    private final ObjectMapper json = new ObjectMapper();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        UPSTREAMS.forEach((name, server) -> registry.add("prop.gateway.upstreams." + name,
                () -> "http://127.0.0.1:" + server.getAddress().getPort()));
    }

    @AfterAll
    static void stop() {
        UPSTREAMS.values().forEach(server -> server.stop(0));
    }

    @ParameterizedTest
    @CsvSource({
            "infrastructure,GET,/clusters", "infrastructure,POST,/clusters",
            "infrastructure,GET,/workloads?clusterId=sample&applicationId=other",
            "infrastructure,GET,/workloads/example", "infrastructure,GET,/applications/example/topology",
            "telemetry,GET,/metrics/example/window?clusterRef=demo&namespace=shop",
            "forecasting,POST,/forecasts/generate", "policy,POST,/policies",
            "policy,GET,/policies/example", "policy,PUT,/policies/example", "policy,DELETE,/policies/example",
            "planning,GET,/plans?correlationId=example", "planning,GET,/plans/example",
            "execution,GET,/operations?workloadId=example", "execution,GET,/operations/example"
    })
    void forwardsEveryApprovedMethodAndPath(String owner, String method, String path) throws Exception {
        var response = send(method, "/api/v1" + path);
        assertThat(response.headers().firstValue("x-test-service")).hasValue(owner);
        assertThat(response.headers().firstValue("x-test-method")).hasValue(method);
        URI expected = URI.create("/api/v1" + path);
        URI forwarded = URI.create(response.headers().firstValue("x-test-path").orElseThrow());
        assertThat(forwarded.getRawPath()).isEqualTo(expected.getRawPath());
        if (expected.getRawQuery() == null) {
            assertThat(forwarded.getRawQuery()).isNull();
        } else {
            assertThat(forwarded.getRawQuery().split("&")).containsExactlyInAnyOrder(expected.getRawQuery().split("&"));
        }
        assertThat(response.statusCode()).isEqualTo(switch (method) {
            case "POST" -> owner.equals("forecasting") ? 202 : 201;
            case "DELETE" -> 204;
            default -> 200;
        });
        if (method.equals("POST") || method.equals("PUT")) {
            assertThat(response.body()).isEqualTo("{\"sample\":true}");
        }
    }

    @Test
    void preservesUpstreamProblemDetail() throws Exception {
        var response = send("GET", "/api/v1/plans/missing");
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.headers().firstValue("content-type")).hasValue("application/problem+json");
        assertThat(json.readTree(response.body())).isEqualTo(json.readTree(PROBLEM));
    }

    @ParameterizedTest
    @CsvSource({"GET,/stub/v1/models/active", "PUT,/stub/v1/fixtures", "POST,/api/v1/workloads",
            "GET,/api/v1/policies", "GET,/api/v1/workloads/a/private", "GET,/v3/api-docs/kubernetes-stub"})
    void excludesUnapprovedPathsAndMethods(String method, String path) throws Exception {
        var response = send(method, path);
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.headers().firstValue("x-test-service")).isEmpty();
    }

    static Stream<String> services() {
        return UPSTREAMS.keySet().stream();
    }

    @ParameterizedTest
    @MethodSource("services")
    void servesRelativeOpenApiDocuments(String service) throws Exception {
        var response = send("GET", "/v3/api-docs/" + service);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.readTree(response.body()).at("/servers/0/url").asText()).isEqualTo("/");
        assertThat(json.readTree(response.body()).at("/info/title").asText()).isEqualTo(service);
    }

    @Test
    void exposesSwaggerUiForAllSixServices() throws Exception {
        var response = send("GET", "/swagger-ui/index.html");
        assertThat(response.statusCode()).isEqualTo(200);
        var config = json.readTree(send("GET", "/v3/api-docs/swagger-config").body());
        assertThat(config.path("urls").size()).isEqualTo(6);
        for (var entry : config.path("urls")) {
            assertThat(entry.path("url").asText()).isEqualTo("/v3/api-docs/" + entry.path("name").asText());
        }
    }

    private HttpResponse<String> send(String method, String path) throws Exception {
        var body = method.equals("POST") || method.equals("PUT")
                ? HttpRequest.BodyPublishers.ofString("{\"sample\":true}") : HttpRequest.BodyPublishers.noBody();
        try (var client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .header("content-type", "application/json").method(method, body).build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }

    private static Map<String, HttpServer> createUpstreams() {
        Map<String, HttpServer> servers = new LinkedHashMap<>();
        for (String service : new String[]{"infrastructure", "telemetry", "forecasting", "policy", "planning", "execution"}) {
            try {
                var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                server.createContext("/", exchange -> {
                    try (exchange) {
                        String path = exchange.getRequestURI().toString();
                        String method = exchange.getRequestMethod();
                        var headers = exchange.getResponseHeaders();
                        headers.set("X-Test-Service", service);
                        headers.set("X-Test-Method", method);
                        headers.set("X-Test-Path", path);
                        headers.set("Content-Type", "application/json");
                        int status = switch (method) {
                            case "POST" -> service.equals("forecasting") ? 202 : 201;
                            case "DELETE" -> 204;
                            default -> 200;
                        };
                        byte[] body = exchange.getRequestBody().readAllBytes();
                        if (path.equals("/v3/api-docs")) {
                            body = ("""
                                    {"openapi":"3.1.0","info":{"title":"%s"},"servers":[{"url":"http://internal:8080"}]}
                                    """.formatted(service)).getBytes(StandardCharsets.UTF_8);
                        } else if (path.endsWith("/missing")) {
                            status = 404;
                            headers.set("Content-Type", "application/problem+json");
                            body = PROBLEM.getBytes(StandardCharsets.UTF_8);
                        }
                        if (status == 204) {
                            exchange.sendResponseHeaders(status, -1);
                        } else {
                            exchange.sendResponseHeaders(status, body.length);
                            exchange.getResponseBody().write(body);
                        }
                    }
                });
                server.start();
                servers.put(service, server);
            } catch (IOException error) {
                throw new IllegalStateException(error);
            }
        }
        return servers;
    }
}
