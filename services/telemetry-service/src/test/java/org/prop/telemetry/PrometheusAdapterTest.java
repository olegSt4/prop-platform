package org.prop.telemetry;

import java.net.ConnectException;
import java.net.SocketTimeoutException;

import org.junit.jupiter.api.Test;
import org.prop.telemetry.application.TelemetryProblem;
import org.prop.telemetry.domain.WorkloadRef;
import org.prop.telemetry.integration.http.PrometheusAdapter;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;

class PrometheusAdapterTest {

    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://prometheus.test");
    private final MockRestServiceServer upstream = MockRestServiceServer.bindTo(builder).build();

    @Test
    void socketTimeoutMapsToGatewayTimeout() {
        upstream.expect(requestTo("http://prometheus.test/stub/v1/metrics?clusterRef=demo&namespace=shop"
                + "&deploymentName=order&sampleCount=2")).andRespond(withException(new SocketTimeoutException()));
        assertThatThrownBy(() -> new PrometheusAdapter(builder.build()).samples(new WorkloadRef("demo", "shop", "order"), 2))
                .isInstanceOfSatisfying(TelemetryProblem.class, problem ->
                        assertThat(problem.code()).isEqualTo("DEPENDENCY_TIMEOUT"));
        upstream.verify();
    }

    @Test
    void refusedConnectionMapsToServiceUnavailable() {
        upstream.expect(requestTo("http://prometheus.test/stub/v1/metrics?clusterRef=demo&namespace=shop"
                + "&deploymentName=order&sampleCount=2")).andRespond(withException(new ConnectException()));
        assertThatThrownBy(() -> new PrometheusAdapter(builder.build()).samples(new WorkloadRef("demo", "shop", "order"), 2))
                .isInstanceOfSatisfying(TelemetryProblem.class, problem ->
                        assertThat(problem.code()).isEqualTo("DEPENDENCY_UNAVAILABLE"));
        upstream.verify();
    }
}
