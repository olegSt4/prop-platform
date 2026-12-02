package org.prop.forecasting;

import java.time.Clock;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.prop.forecasting.ForecastUpstreams.*;
import static org.prop.forecasting.config.ForecastAmqpConfiguration.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class ForecastRabbitIT {

    private static final String FORECAST_QUEUE = "planning.forecasts";
    private static final String DEAD_QUEUE = FORECAST_QUEUE + ".dlq";
    private static final Binding FORECAST_BINDING = new Binding(FORECAST_QUEUE, Binding.DestinationType.QUEUE,
            EVENTS_EXCHANGE, FORECAST_ROUTING_KEY, null);

    @Container
    private static final RabbitMQContainer BROKER = new RabbitMQContainer(DockerImageName.parse(
            // ADR-017 RabbitMQ 4.4.1-management. Testcontainers 1.21 parses the digest-only syntax.
            "rabbitmq@sha256:d74949457982b2e9d353f8c983f6b490b3b19b83c75209761c338df4c886fc52"));

    private static final ForecastUpstreams UPSTREAM = new ForecastUpstreams();

    @Autowired private MockMvc mvc;
    @Autowired private RabbitTemplate rabbit;
    @Autowired private RabbitAdmin admin;
    @Autowired private ObjectMapper json;
    @MockitoBean private Clock clock;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        UPSTREAM.properties(registry);
        registry.add("spring.rabbitmq.host", BROKER::getHost);
        registry.add("spring.rabbitmq.port", BROKER::getAmqpPort);
        registry.add("spring.rabbitmq.username", BROKER::getAdminUsername);
        registry.add("spring.rabbitmq.password", BROKER::getAdminPassword);
    }

    @BeforeEach
    void reset() {
        UPSTREAM.reset();
        when(clock.instant()).thenReturn(NOW);
        admin.purgeQueue(FORECAST_QUEUE, false);
        admin.purgeQueue(DEAD_QUEUE, false);
    }

    @AfterAll
    static void stopUpstream() {
        UPSTREAM.close();
    }

    @Test
    void publishesConfirmedRoutedJsonOnlyAfterReadingAllHttpInputs() throws Exception {
        String response = generate().andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.predictedRps").value(270.0))
                .andReturn().getResponse().getContentAsString();
        assertThat(UPSTREAM.requests()).containsExactly(WORKLOAD_PATH, TOPOLOGY_PATH, MODEL_PATH,
                METRICS_PATH + "?" + METRICS_QUERY);

        Message received = rabbit.receive(FORECAST_QUEUE);
        assertThat(received).isNotNull();
        assertThat(received.getMessageProperties().getContentType()).isEqualTo("application/json");
        assertThat(received.getMessageProperties().getReceivedDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
        assertThat(received.getMessageProperties().getReceivedRoutingKey()).isEqualTo(FORECAST_ROUTING_KEY);
        JsonNode envelope = json.readTree(received.getBody());
        JsonNode accepted = json.readTree(response);
        assertThat(envelope.path("eventId").asText()).isEqualTo(received.getMessageProperties().getMessageId());
        assertThat(envelope.path("eventType").asText()).isEqualTo("ForecastCreated");
        assertThat(envelope.path("schemaVersion").intValue()).isEqualTo(1);
        assertThat(envelope.path("correlationId")).isEqualTo(accepted.path("correlationId"));
        assertThat(envelope.path("occurredAt").asText()).isEqualTo(NOW.toString());
        JsonNode forecast = envelope.path("payload");
        assertThat(forecast.path("forecastId")).isEqualTo(accepted.path("forecastId"));
        assertThat(forecast.path("correlationId")).isEqualTo(envelope.path("correlationId"));
        assertThat(forecast.at("/workload/workloadId").asText()).isEqualTo(WORKLOAD.toString());
        assertThat(forecast.at("/topology/edges/0/targetWorkloadId").asText()).isEqualTo(OTHER_WORKLOAD.toString());
        assertThat(forecast.at("/model/parameters/windowSize").intValue()).isEqualTo(5);
        assertThat(forecast.at("/predicted/rps").doubleValue()).isEqualTo(270);
        assertThat(forecast.at("/predicted/cpuPercent").doubleValue()).isEqualTo(50);
        assertThat(forecast.at("/predicted/networkBytesPerSecond").doubleValue()).isEqualTo(1000);
        assertThat(forecast.path("validUntil").asText()).isEqualTo(NOW.plusSeconds(50).toString());
        assertThat(rabbit.receive(FORECAST_QUEUE)).isNull();
    }

    @Test
    void rejectedTelemetryReturns422AndLeavesQueueEmpty() throws Exception {
        UPSTREAM.metrics = new Reply(422, "{\"code\":\"INVALID_METRICS\"}");
        generate().andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INVALID_METRICS"));
        assertThat(rabbit.receive(FORECAST_QUEUE)).isNull();
    }

    @Test
    void mandatoryReturnNeverProducesAcceptedResponse() throws Exception {
        admin.removeBinding(FORECAST_BINDING);
        try {
            generate().andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("PUBLICATION_FAILED"))
                    .andExpect(jsonPath("$.forecastId").isString())
                    .andExpect(jsonPath("$.correlationId").isString());
            assertThat(rabbit.receive(FORECAST_QUEUE)).isNull();
        } finally {
            admin.declareBinding(FORECAST_BINDING);
        }
    }

    @Test
    void declaresDurableTopicAndDirectExchangesAndRoutesDeadLetters() {
        assertThat(admin.getQueueInfo(FORECAST_QUEUE)).isNotNull();
        assertThat(admin.getQueueInfo(DEAD_QUEUE)).isNotNull();
        rabbit.execute(channel -> {
            // Exact redeclarations fail at the broker if the type, durability or DLX arguments differ.
            channel.exchangeDeclare(EVENTS_EXCHANGE, "topic", true);
            channel.exchangeDeclare("prop.dlx", "direct", true);
            channel.queueDeclare(FORECAST_QUEUE, true, false, false,
                    java.util.Map.of("x-dead-letter-exchange", "prop.dlx", "x-dead-letter-routing-key", FORECAST_QUEUE));
            channel.queueDeclare(DEAD_QUEUE, true, false, false, java.util.Map.of());
            return null;
        });
        rabbit.convertAndSend(EVENTS_EXCHANGE, FORECAST_ROUTING_KEY, "dead-letter probe");
        rabbit.execute(channel -> {
            var delivery = channel.basicGet(FORECAST_QUEUE, false);
            assertThat(delivery).isNotNull();
            channel.basicReject(delivery.getEnvelope().getDeliveryTag(), false);
            return null;
        });
        Message dead = rabbit.receive(DEAD_QUEUE, 3000);
        assertThat(dead).isNotNull();
        assertThat(dead.getMessageProperties().getReceivedRoutingKey()).isEqualTo(FORECAST_QUEUE);
        assertThat(dead.getMessageProperties().getHeaders()).containsKey("x-death");
    }

    private ResultActions generate() throws Exception {
        return mvc.perform(post(FORECAST_PATH).contentType(MediaType.APPLICATION_JSON).content(REQUEST));
    }
}
