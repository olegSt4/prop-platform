package org.prop.execution.integration.http;

import java.net.ConnectException;
import java.net.SocketException;
import java.time.Clock;
import java.time.ZoneOffset;

import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.prop.execution.integration.http.KubernetesAdapter.MutationFailure;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.prop.execution.ExecutionFixtures.NOW;
import static org.prop.execution.ExecutionFixtures.WORKLOAD;
import static org.prop.execution.domain.ExecutionTypes.Reason;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;

class KubernetesAdapterTest {

    private final RestClient.Builder client = RestClient.builder().baseUrl("http://kubernetes.test");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(client).build();
    private final KubernetesAdapter adapter = new KubernetesAdapter(client.build(), mock(Validator.class),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void distinguishesFailedConnectionFromLostResponse() {
        String url = "http://kubernetes.test/stub/v1/clusters/demo-cluster/deployments/shop/order-service/replicas";
        server.expect(requestTo(url)).andRespond(withException(new ConnectException("Connection refused")));
        server.expect(requestTo(url)).andRespond(withException(new SocketException("Connection reset")));
        assertThatThrownBy(() -> adapter.setTarget(WORKLOAD, 5, NOW.plusSeconds(1)))
                .isInstanceOfSatisfying(MutationFailure.class,
                        failure -> assertThat(failure.reason()).isEqualTo(Reason.SCALING_REQUEST_FAILED));
        assertThatThrownBy(() -> adapter.setTarget(WORKLOAD, 5, NOW.plusSeconds(1)))
                .isInstanceOfSatisfying(MutationFailure.class,
                        failure -> assertThat(failure.reason()).isEqualTo(Reason.SCALING_RESULT_UNKNOWN));
        server.verify();
    }

    @Test
    void expiryAtTheHttpBoundaryPreventsAnyRequest() {
        assertThatThrownBy(() -> adapter.setTarget(WORKLOAD, 5, NOW))
                .isInstanceOfSatisfying(MutationFailure.class,
                        failure -> assertThat(failure.reason()).isEqualTo(Reason.PLAN_EXPIRED));
        server.verify();
    }
}
