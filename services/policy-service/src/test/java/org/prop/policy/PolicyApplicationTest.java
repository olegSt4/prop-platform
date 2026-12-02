package org.prop.policy;

import org.junit.jupiter.api.Test;
import org.prop.policy.persistence.PolicyStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.boot.actuate.health.Status;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "spring.autoconfigure.exclude="
        + "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration"
        + ",org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration"
        + ",org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration")
class PolicyApplicationTest {

    @MockitoBean
    private PolicyStore store;

    @Autowired
    private Environment environment;

    @Autowired
    private HealthEndpoint healthEndpoint;

    @Test
    void loadsContextWithHealthSupport() {
        assertThat(environment.getProperty("spring.application.name")).isEqualTo("policy-service");
        assertThat(environment.getProperty("server.port")).isEqualTo("8080");
        assertThat(healthEndpoint.health().getStatus()).isEqualTo(Status.UP);
    }
}
