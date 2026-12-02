package org.prop.telemetry;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class MetricWindowHttpTest {

    private static final UUID WORKLOAD = UUID.fromString("21b5e33e-b2d3-443b-ab9e-ad7d3e8c8353");
    private static final Instant NOW = Instant.parse("2026-01-01T00:03:00Z");
    private static final String EARLIER = "2026-01-01T00:00:40.123Z";
    private static final String LATEST = "2026-01-01T00:02:00Z";
    private static final HttpServer UPSTREAM = upstream();
    private static volatile Reply reply;
    private static volatile String lastQuery;

    @Autowired private MockMvc mvc;
    @MockitoBean private Clock clock;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("prop.prometheus.base-url", () -> "http://127.0.0.1:" + UPSTREAM.getAddress().getPort());
    }

    @AfterAll
    static void stopServer() {
        UPSTREAM.stop(0);
    }

    @Test
    void preservesValuesAndIrregularTimestampsAtFreshnessBoundary() throws Exception {
        setMetrics(sample(EARLIER, "80", "0", "5") + "," + sample(LATEST, "120", "100", "0"));
        mvc.perform(request(WORKLOAD.toString()).param("sampleCount", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.workloadId").value(WORKLOAD.toString()))
                .andExpect(jsonPath("$.samples.length()").value(2))
                .andExpect(jsonPath("$.samples[0].timestamp").value(EARLIER))
                .andExpect(jsonPath("$.samples[0].rps").value(80.0))
                .andExpect(jsonPath("$.samples[1].timestamp").value(LATEST))
                .andExpect(jsonPath("$.samples[1].cpuPercent").value(100.0))
                .andExpect(jsonPath("$.samples[1].networkBytesPerSecond").value(0.0));
        assertThat(lastQuery).isEqualTo("clusterRef=demo-cluster&namespace=shop&deploymentName=order-service&sampleCount=2");
    }

    @Test
    void omittedSampleCountUsesFive() throws Exception {
        setMetrics("");
        mvc.perform(request(WORKLOAD.toString())).andExpect(status().isUnprocessableEntity());
        assertThat(lastQuery).endsWith("&sampleCount=5");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-01-01T00:00:40.123Z", "2026-01-01T00:00:39Z",
            "2026-01-01T00:03:00.001Z", "2026-01-01T00:01:59.999Z", "not-a-timestamp"})
    void rejectsDuplicateUnorderedFutureStaleAndMalformedTimestamps(String latest) throws Exception {
        setMetrics(sample(EARLIER, "1", "2", "3") + "," + sample(latest, "4", "5", "6"));
        assertInvalidMetrics();
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1,5,6", "4,-1,6", "4,101,6", "4,5,-1", "\"NaN\",5,6",
            "4,\"Infinity\",6", "4,5,1e400", "4,5,null"})
    void rejectsInvalidValuesAndUnalignedRows(String fields) throws Exception {
        String[] values = fields.split(",");
        setMetrics(sample(EARLIER, "1", "2", "3") + "," + sample(LATEST, values[0], values[1], values[2]));
        assertInvalidMetrics();
    }

    @Test
    void rejectsMissingSamplesAndStubFixtureShortfall() throws Exception {
        setMetrics(sample(EARLIER, "1", "2", "3"));
        assertInvalidMetrics();
        reply = new Reply(200, "{}");
        assertInvalidMetrics();
        reply = new Reply(400, "{}");
        assertInvalidMetrics();
    }

    @Test
    void mapsUnknownWorkloadAndDependencyErrors() throws Exception {
        reply = new Reply(404, "{}");
        mvc.perform(request(WORKLOAD.toString())).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        reply = new Reply(503, "{}");
        mvc.perform(request(WORKLOAD.toString())).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));
        reply = new Reply(504, "{}");
        mvc.perform(request(WORKLOAD.toString())).andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_TIMEOUT"));
        reply = new Reply(200, "{oops");
        mvc.perform(request(WORKLOAD.toString())).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_ERROR"));
    }

    @Test
    void rejectsInvalidRequestParameters() throws Exception {
        mvc.perform(request("not-a-uuid")).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(request(WORKLOAD.toString()).param("sampleCount", "61"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/metrics/{id}/window", WORKLOAD).param("clusterRef", " "))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/metrics/{id}/window", WORKLOAD).param("clusterRef", " ")
                        .param("namespace", "shop").param("deploymentName", "order-service"))
                .andExpect(status().isBadRequest());
    }

    private void assertInvalidMetrics() throws Exception {
        mvc.perform(request(WORKLOAD.toString()).param("sampleCount", "2"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("INVALID_METRICS"))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.correlationId").hasJsonPath())
                .andExpect(jsonPath("$.correlationId").isEmpty());
    }

    private void setMetrics(String samples) {
        when(clock.instant()).thenReturn(NOW);
        reply = new Reply(200, "{\"samples\":[" + samples + "]}");
    }

    private static MockHttpServletRequestBuilder request(String workloadId) {
        return get("/api/v1/metrics/{id}/window", workloadId).param("clusterRef", "demo-cluster")
                .param("namespace", "shop").param("deploymentName", "order-service");
    }

    private static String sample(String timestamp, String rps, String cpu, String network) {
        return """
                {"timestamp":"%s","rps":%s,"cpuPercent":%s,"networkBytesPerSecond":%s}
                """.formatted(timestamp, rps, cpu, network);
    }

    private static HttpServer upstream() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/stub/v1/metrics", exchange -> {
                try (exchange) {
                    lastQuery = exchange.getRequestURI().getRawQuery();
                    Reply response = reply;
                    byte[] body = response.body().getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", MediaType.APPLICATION_JSON_VALUE);
                    exchange.sendResponseHeaders(response.status(), body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            server.start();
            return server;
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
    }

    private record Reply(int status, String body) {
    }
}
