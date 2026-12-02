package org.prop.stub.kubernetes;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.boot.actuate.health.Status;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class KubernetesStubApplicationTest {

    @Autowired
    private Environment environment;

    @Autowired
    private HealthEndpoint healthEndpoint;

    @Test
    void loadsContextWithHealthSupport() {
        assertThat(environment.getProperty("spring.application.name")).isEqualTo("kubernetes-stub");
        assertThat(environment.getProperty("server.port")).isEqualTo("8080");
        assertThat(healthEndpoint.health().getStatus()).isEqualTo(Status.UP);
    }
}
