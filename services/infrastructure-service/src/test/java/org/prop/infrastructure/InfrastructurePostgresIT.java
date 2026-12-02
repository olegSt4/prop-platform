package org.prop.infrastructure;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class InfrastructurePostgresIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(DockerImageName.parse(
            // ADR-017 PostgreSQL 17.12. Use digest-only syntax for Testcontainers' image parser.
            "postgres@sha256:97fb53376be3e4fb1a8a61421daa69dcc3bf2fa39bda3259f5245f9a455af1a9"))
            .withDatabaseName("infrastructure_db");

    private static final HttpServer UPSTREAM = startUpstream();

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("prop.kubernetes.base-url",
                () -> "http://127.0.0.1:" + UPSTREAM.getAddress().getPort());
    }

    @AfterAll
    static void stopUpstream() {
        UPSTREAM.stop(0);
    }

    private static HttpServer startUpstream() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", InfrastructurePostgresIT::respond);
            server.start();
            return server;
        } catch (IOException error) {
            throw new IllegalStateException("Could not start local test HTTP server", error);
        }
    }

    private static void reply(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        try (var stream = exchange.getResponseBody()) {
            stream.write(body);
        }
    }

    private static volatile int desired;

    @BeforeEach
    void reset() {
        desired = 2;
        jdbc.execute("TRUNCATE topology_edges, managed_workloads, applications, clusters");
    }

    @Test
    void registersDiscoversFiltersAndReturnsLiveStateWithStableIds() throws Exception {
        String first = register("demo-cluster");
        String second = register("other-cluster");
        assertThat(first).isNotEqualTo(second);
        mvc.perform(get("/api/v1/clusters")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));

        var firstWorkloads = json.readTree(mvc.perform(get("/api/v1/workloads").param("clusterId", first))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(3))
                .andReturn().getResponse().getContentAsString());
        var order = firstWorkloads.get(1);
        String workloadId = order.at("/identity/workloadId").asText();
        String applicationId = order.at("/identity/applicationId").asText();
        String secondWorkloadId = json.readTree(mvc.perform(get("/api/v1/workloads").param("clusterId", second))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .get(1).at("/identity/workloadId").asText();
        assertThat(workloadId).isNotEqualTo(secondWorkloadId);
        mvc.perform(get("/api/v1/workloads").param("clusterId", second).param("applicationId", applicationId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/v1/workloads").param("applicationId", applicationId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        mvc.perform(get("/api/v1/applications/{id}/topology", applicationId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.workloads.length()").value(2))
                .andExpect(jsonPath("$.edges.length()").value(1));
        desired = 5;
        mvc.perform(get("/api/v1/workloads/{id}", workloadId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.identity.workloadId").value(workloadId))
                .andExpect(jsonPath("$.state.desiredReplicas").value(5))
                .andExpect(jsonPath("$.state.readyReplicas").value(2));
        mvc.perform(get("/api/v1/workloads/{id}", secondWorkloadId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state.desiredReplicas").value(2));
        mvc.perform(get("/api/v1/workloads/{id}", UUID.randomUUID())).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/applications/{id}/topology", UUID.randomUUID())).andExpect(status().isNotFound());
    }

    @Test
    void deniedAndFailedDiscoveryDoNotPersistAndDuplicateReturnsConflict() throws Exception {
        postCluster("denied").andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        postCluster("broken").andExpect(status().isBadGateway()).andExpect(jsonPath("$.code").value("DEPENDENCY_ERROR"));
        for (String table : new String[]{"clusters", "applications", "managed_workloads", "topology_edges"}) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class)).isZero();
        }
        register("demo-cluster");
        postCluster("demo-cluster").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_EXISTS"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM clusters", Integer.class)).isEqualTo(1);
    }

    @Test
    void migrationEnforcesScopedIdentityAndOwnershipConstraints() throws Exception {
        register("demo-cluster");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE success", Integer.class))
                .isPositive();
        assertThatThrownBy(() -> jdbc.update("INSERT INTO clusters VALUES (?, 'demo-cluster', 'Duplicate')",
                UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO managed_workloads (id,cluster_id,application_id,namespace,deployment_name)
                SELECT ?,cluster_id,application_id,namespace,deployment_name FROM managed_workloads LIMIT 1
                """, UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO topology_edges (id,application_id,source_workload_id,target_workload_id)
                SELECT ?,application_id,source_workload_id,? FROM topology_edges LIMIT 1
                """, UUID.randomUUID(), UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
    }

    private String register(String ref) throws Exception {
        return json.readTree(postCluster(ref).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).get("clusterId").asText();
    }

    private org.springframework.test.web.servlet.ResultActions postCluster(String ref) throws Exception {
        return mvc.perform(post("/api/v1/clusters").contentType(MediaType.APPLICATION_JSON)
                .content("{\"clusterRef\":\"%s\",\"name\":\"Demo\"}".formatted(ref)));
    }

    private static void respond(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        if (path.endsWith("/access")) {
            if (path.contains("/denied/")) {
                reply(exchange, 403, "{}");
            } else {
                reply(exchange, 200, "{\"authorized\":true}");
            }
        } else if (path.endsWith("/deployments")) {
            reply(exchange, 200, """
                    [{"namespace":"shop","deploymentName":"order","applicationName":"store","desiredReplicas":2,"readyReplicas":2},
                     {"namespace":"shop","deploymentName":"payment","applicationName":"store","desiredReplicas":1,"readyReplicas":1},
                     {"namespace":"other","deploymentName":"order","applicationName":"backoffice","desiredReplicas":2,"readyReplicas":2}]
                    """);
        } else if (path.endsWith("/topology")) {
            if (path.contains("/broken/")) {
                reply(exchange, 200, "{\"applicationName\":\"store\",\"edges\":[{}]}");
            } else {
                reply(exchange, 200, """
                        {"applicationName":"store","edges":[{"sourceDeploymentName":"order","targetDeploymentName":"payment"}]}
                        """);
            }
        } else {
            String[] segments = path.split("/");
            String namespace = segments[segments.length - 2];
            String name = segments[segments.length - 1];
            int currentDesired = path.contains("/demo-cluster/") ? desired : 2;
            reply(exchange, 200, """
                    {"namespace":"%s","deploymentName":"%s","applicationName":"%s","desiredReplicas":%d,"readyReplicas":2}
                    """.formatted(namespace, name, namespace.equals("shop") ? "store" : "backoffice", currentDesired));
        }
    }
}
