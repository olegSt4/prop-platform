package org.prop.planning;

import org.junit.jupiter.api.Test;
import org.prop.planning.integration.messaging.ConfirmedPlanPublisher;
import org.prop.planning.persistence.PlanStore;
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
        + ",org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration"
        + ",org.springframework.boot.autoconfigure.amqp.RabbitAutoConfiguration")
class PlanningApplicationTest {

    @MockitoBean private PlanStore store;
    @MockitoBean private ConfirmedPlanPublisher publisher;

    @Autowired
    private Environment environment;

    @Autowired
    private HealthEndpoint healthEndpoint;

    @Test
    void loadsContextWithHealthSupport() {
        assertThat(environment.getProperty("spring.application.name")).isEqualTo("planning-service");
        assertThat(environment.getProperty("server.port")).isEqualTo("8080");
        assertThat(healthEndpoint.health().getStatus()).isEqualTo(Status.UP);
    }
}
