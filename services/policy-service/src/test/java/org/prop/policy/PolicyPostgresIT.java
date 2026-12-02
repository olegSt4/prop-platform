package org.prop.policy;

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
class PolicyPostgresIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(DockerImageName.parse(
            // ADR-017 PostgreSQL 17.12. Use digest-only syntax for Testcontainers' image parser.
            "postgres@sha256:97fb53376be3e4fb1a8a61421daa69dcc3bf2fa39bda3259f5245f9a455af1a9"))
            .withDatabaseName("policy_db");

    private static final HttpServer UPSTREAM = startUpstream();

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("prop.infrastructure.base-url",
                () -> "http://127.0.0.1:" + UPSTREAM.getAddress().getPort());
    }

    @AfterAll
    static void stopUpstream() {
        UPSTREAM.stop(0);
    }

    private static HttpServer startUpstream() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", PolicyPostgresIT::respond);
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

    private static final UUID WORKLOAD = UUID.randomUUID();
    private static final UUID UNAVAILABLE = UUID.randomUUID();
    private static final String PATH = "/api/v1/policies/" + WORKLOAD;
    private static final String DISABLED = """
            {"minReplicas":1,"maxReplicas":10,"maxRpsPerReplica":100,"cooldownSeconds":0,"enabled":false}
            """;

    @BeforeEach
    void reset() {
        jdbc.execute("TRUNCATE scaling_policies");
    }

    @Test
    void createsReadsUpdatesDeletesAndReplacesPolicy() throws Exception {
        String originalId = json.readTree(create(WORKLOAD).andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(1)).andExpect(jsonPath("$.settings.enabled").value(false))
                .andReturn().getResponse().getContentAsString()).get("policyId").asText();
        create(WORKLOAD).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_EXISTS"));
        mvc.perform(get(PATH)).andExpect(status().isOk()).andExpect(jsonPath("$.policyId").value(originalId));
        mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(DISABLED.replace("false", "true")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.settings.enabled").value(true)).andExpect(jsonPath("$.policyId").value(originalId));
        mvc.perform(get(PATH)).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
        mvc.perform(delete(PATH)).andExpect(status().isNoContent());
        mvc.perform(get(PATH)).andExpect(status().isNotFound());
        mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(DISABLED)).andExpect(status().isNotFound());
        mvc.perform(delete(PATH)).andExpect(status().isNotFound());
        String replacementId = json.readTree(create(WORKLOAD).andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(1)).andReturn().getResponse().getContentAsString())
                .get("policyId").asText();
        assertThat(replacementId).isNotEqualTo(originalId);
    }

    @Test
    void rejectsUnregisteredAndUnavailableWorkloadsWithoutWrites() throws Exception {
        create(UUID.randomUUID()).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        create(UNAVAILABLE).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM scaling_policies", Integer.class)).isZero();
    }

    @Test
    void migrationEnforcesUniquenessAndFiniteCapacity() throws Exception {
        create(WORKLOAD).andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE success", Integer.class))
                .isPositive();
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO scaling_policies VALUES (?, ?, 1, 1, 10, 100, 0, TRUE)
                """, UUID.randomUUID(), WORKLOAD)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO scaling_policies VALUES (?, ?, 1, 1, 10, 'NaN'::double precision, 0, TRUE)
                """, UUID.randomUUID(), UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
    }

    private org.springframework.test.web.servlet.ResultActions create(UUID workloadId) throws Exception {
        return mvc.perform(post("/api/v1/policies").contentType(MediaType.APPLICATION_JSON)
                .content("{\"workloadId\":\"%s\",\"settings\":%s}".formatted(workloadId, DISABLED)));
    }

    private static void respond(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        if (path.equals("/api/v1/workloads/" + WORKLOAD)) {
            reply(exchange, 200, """
                    {"identity":{"workloadId":"%s","clusterId":"%s","applicationId":"%s",
                      "namespace":"shop","deploymentName":"order","clusterRef":"demo-cluster"},
                     "authorized":true,"state":{"desiredReplicas":2,"readyReplicas":2}}
                    """.formatted(WORKLOAD, WORKLOAD, WORKLOAD));
        } else if (path.equals("/api/v1/workloads/" + UNAVAILABLE)) {
            reply(exchange, 503, "{}");
        } else {
            reply(exchange, 404, "{}");
        }
    }
}
