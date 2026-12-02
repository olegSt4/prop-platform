package org.prop.policy;

import java.net.ConnectException;
import java.net.http.HttpTimeoutException;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.prop.policy.application.ServiceProblem;
import org.prop.policy.integration.http.InfrastructureAdapter;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class InfrastructureAdapterTest {

    private final UUID id = UUID.randomUUID();
    private MockRestServiceServer server;
    private InfrastructureAdapter adapter;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://infrastructure");
        server = MockRestServiceServer.bindTo(builder).build();
        adapter = new InfrastructureAdapter(builder.build());
    }

    @Test
    void handlesUnknownWorkload() {
        server.expect(requestTo(url())).andRespond(withResourceNotFound());
        assertFailure("NOT_FOUND");
    }

    @Test
    void handlesConnectionFailure() {
        server.expect(requestTo(url())).andRespond(withException(new ConnectException("unavailable")));
        assertFailure("DEPENDENCY_UNAVAILABLE");
    }

    @Test
    void handlesTimeout() {
        server.expect(requestTo(url())).andRespond(withException(new HttpTimeoutException("timed out")));
        assertFailure("DEPENDENCY_TIMEOUT");
    }

    @Test
    void rejectsMissingIdentity() {
        server.expect(requestTo(url())).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        assertFailure("DEPENDENCY_ERROR");
    }

    private String url() {
        return "http://infrastructure/api/v1/workloads/" + id;
    }

    private void assertFailure(String code) {
        assertThatThrownBy(() -> adapter.requireRegistered(id))
                .isInstanceOfSatisfying(ServiceProblem.class, error -> assertThat(error.code()).isEqualTo(code));
    }
}
