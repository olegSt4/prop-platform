package org.prop.infrastructure;

import java.net.http.HttpTimeoutException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.prop.infrastructure.application.ServiceProblem;
import org.prop.infrastructure.domain.DiscoveredCluster.Deployment;
import org.prop.infrastructure.integration.http.KubernetesAdapter;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class KubernetesAdapterTest {

    private static final String PREFIX = "http://stub/stub/v1/clusters/demo";
    private MockRestServiceServer server;
    private KubernetesAdapter adapter;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://stub");
        server = MockRestServiceServer.bindTo(builder).build();
        adapter = new KubernetesAdapter(builder.build());
    }

    @Test
    void mapsTopologyToScopedDeployments() {
        server.expect(requestTo(PREFIX + "/access")).andRespond(withSuccess("{\"authorized\":true}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(PREFIX + "/deployments")).andRespond(withSuccess("""
                [{"namespace":"shop","deploymentName":"order","applicationName":"store","desiredReplicas":2,"readyReplicas":1},
                 {"namespace":"shop","deploymentName":"payment","applicationName":"store","desiredReplicas":1,"readyReplicas":1}]
                """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(PREFIX + "/topology")).andRespond(withSuccess("""
                {"applicationName":"store","edges":[{"sourceDeploymentName":"order","targetDeploymentName":"payment"}]}
                """, MediaType.APPLICATION_JSON));
        assertThat(adapter.discover("demo").edges()).singleElement().satisfies(edge -> {
            assertThat(edge.source()).isEqualTo(new Deployment("shop", "order", "store"));
            assertThat(edge.target()).isEqualTo(new Deployment("shop", "payment", "store"));
        });
        server.verify();
    }

    @Test
    void deniesFalseAccessWithoutDiscovery() {
        server.expect(requestTo(PREFIX + "/access")).andRespond(withSuccess("{\"authorized\":false}", MediaType.APPLICATION_JSON));
        assertFailure("ACCESS_DENIED");
        server.verify();
    }

    @Test
    void classifiesTransportTimeout() {
        server.expect(requestTo(PREFIX + "/access")).andRespond(withException(new HttpTimeoutException("timed out")));
        assertFailure("DEPENDENCY_TIMEOUT");
    }

    @Test
    void classifiesUnavailableDependency() {
        server.expect(requestTo(PREFIX + "/access")).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        assertFailure("DEPENDENCY_UNAVAILABLE");
    }

    @Test
    void rejectsMalformedResponse() {
        server.expect(requestTo(PREFIX + "/access")).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        assertFailure("DEPENDENCY_ERROR");
    }

    private void assertFailure(String code) {
        assertThatThrownBy(() -> adapter.discover("demo"))
                .isInstanceOfSatisfying(ServiceProblem.class, error -> assertThat(error.code()).isEqualTo(code));
    }
}
