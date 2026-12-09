package org.prop.planning;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.prop.planning.application.DecisionEngine;
import org.prop.planning.domain.Plan;
import org.prop.planning.integration.messaging.ConfirmedPlanPublisher;
import org.prop.planning.persistence.PlanStore;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.prop.planning.PlanningFixtures.*;
import static org.prop.planning.config.PlanningAmqpConfiguration.*;
import static org.prop.planning.domain.PlanningTypes.*;
import static org.prop.planning.integration.messaging.PlanningEvents.*;
import static org.prop.planning.persistence.PlanStore.PublishResult.NOT_DELIVERED;
import static org.prop.planning.persistence.PlanStore.PublishResult.UNCERTAIN;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class PlanningIT {

    private static final String PLANS = "execution.plans";
    private static final List<String> QUEUES = List.of(FORECASTS, OUTCOMES, PLANS,
            FORECASTS + ".dlq", OUTCOMES + ".dlq", PLANS + ".dlq");

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(DockerImageName.parse(
            // ADR-017 PostgreSQL 17.12, in the digest-only syntax supported by Testcontainers.
            "postgres@sha256:97fb53376be3e4fb1a8a61421daa69dcc3bf2fa39bda3259f5245f9a455af1a9"))
            .withDatabaseName("planning_db");
    @Container
    private static final RabbitMQContainer BROKER = new RabbitMQContainer(DockerImageName.parse(
            // ADR-017 RabbitMQ 4.4.1 Management.
            "rabbitmq@sha256:d74949457982b2e9d353f8c983f6b490b3b19b83c75209761c338df4c886fc52"));

    private static final TestUpstream UPSTREAM = new TestUpstream();

    private final AtomicReference<Instant> now = new AtomicReference<>();
    @MockitoBean private Clock clock;
    @MockitoSpyBean private ConfirmedPlanPublisher publisher;
    @Autowired private RabbitAdmin admin;
    @Autowired private RabbitTemplate rabbit;
    @Autowired private RabbitListenerEndpointRegistry listeners;
    @Autowired private JdbcTemplate db;
    @Autowired private PlanStore store;
    @Autowired private ObjectMapper json;
    @Autowired private MockMvc mvc;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.rabbitmq.host", BROKER::getHost);
        properties.add("spring.rabbitmq.port", BROKER::getAmqpPort);
        properties.add("spring.rabbitmq.username", BROKER::getAdminUsername);
        properties.add("spring.rabbitmq.password", BROKER::getAdminPassword);
        properties.add("prop.infrastructure.base-url", UPSTREAM::baseUrl);
        properties.add("prop.policy.base-url", UPSTREAM::baseUrl);
    }

    @BeforeEach
    void resetFixtures() {
        now.set(NOW);
        when(clock.instant()).thenAnswer(ignored -> now.get());
        UPSTREAM.reset(json);
        declareExecutionDestination();
        QUEUES.forEach(name -> admin.purgeQueue(name, false));
        db.update("delete from planning_event_receipt");
        db.update("delete from resource_plan");
    }

    @AfterAll
    static void stopHttpFixture() {
        UPSTREAM.server.stop(0);
    }

    @Test
    void migratesAndPublishesVersionedPlanThenAcksReplayWithoutRecalculation() throws Exception {
        Envelope<Forecast> event = forecastEvent(forecast(450, NOW));
        send("forecast.created", event);
        Message routed = receive(PLANS);
        JsonNode envelope = json.readTree(routed.getBody());
        UUID planId = UUID.fromString(envelope.at("/payload/planId").asText());
        await(() -> store.get(planId).orElseThrow().publicationState() == PublicationState.CONFIRMED);
        assertThat(routed.getMessageProperties().getReceivedDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
        assertThat(envelope.size()).isEqualTo(6);
        assertThat(envelope.path("eventType").asText()).isEqualTo("ResourcePlanCreated");
        assertThat(envelope.path("schemaVersion").intValue()).isEqualTo(1);
        assertThat(envelope.path("correlationId").asText()).isEqualTo(event.correlationId().toString());
        assertThat(envelope.at("/payload/correlationId")).isEqualTo(envelope.path("correlationId"));
        assertThat(envelope.at("/payload/forecast/forecastId").asText()).isEqualTo(event.payload().forecastId().toString());
        assertThat(envelope.at("/payload/policy/workloadId").asText()).isEqualTo(WORKLOAD.workloadId().toString());
        assertThat(envelope.at("/payload/expectedState/readyReplicas").asInt()).isEqualTo(2);
        assertThat(envelope.at("/payload/targetReplicas").asInt()).isEqualTo(5);
        assertThat(envelope.at("/payload/decision").asText()).isEqualTo("SCALE_UP");
        assertThat(envelope.at("/payload/expiresAt").asText()).isEqualTo(NOW.plusSeconds(30).toString());
        assertThat(envelope.at("/payload/status").isMissingNode()).isTrue();

        // Reordered JSON members still represent the same event.
        var reordered = json.createObjectNode();
        for (String key : List.of("payload", "occurredAt", "eventType", "schemaVersion", "correlationId", "eventId")) {
            reordered.set(key, json.valueToTree(event).get(key));
        }
        send("forecast.created", reordered);
        send("forecast.created", forecastEvent(event.payload()));
        await(() -> receipts() == 2);
        assertThat(rows()).isEqualTo(1);
        assertThat(UPSTREAM.calls()).isEqualTo(3);
        assertThat(rabbit.receive(PLANS, 200)).isNull();
        assertThat(rabbit.receive(FORECASTS + ".dlq", 200)).isNull();
        verify(publisher, times(1)).send(anyString());

        assertThatThrownBy(() -> db.update("""
                insert into resource_plan
                  (plan_id, forecast_id, correlation_id, workload_id, snapshot, status, publication_state, reason,
                   created_at, completed_at)
                select ?, forecast_id, correlation_id, workload_id, snapshot, 'REJECTED', 'NOT_SENT', 'STALE_FORECAST',
                       created_at, created_at from resource_plan where plan_id = ?
                """, UUID.randomUUID(), planId)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(db.queryForObject("select success from flyway_schema_history where version = '1'", Boolean.class))
                .isTrue();

        mvc.perform(get("/api/v1/plans/{id}", planId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.publicationState").value("CONFIRMED"));
        mvc.perform(get("/api/v1/plans").param("correlationId", event.correlationId().toString())
                        .param("workloadId", WORKLOAD.workloadId().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/v1/plans").param("workloadId", UUID.randomUUID().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));

        assertTopology();
    }

    @Test
    void storesBusinessRejectionsAndNoActionWithoutPublishing() throws Exception {
        assertDecision(forecast(450, NOW.minusSeconds(60)), Status.REJECTED, Reason.STALE_FORECAST);
        assertThat(UPSTREAM.calls()).isZero();
        UPSTREAM.workload = new Reply(404, "{}");
        assertDecision(forecast(450, NOW), Status.REJECTED, Reason.WORKLOAD_NOT_REGISTERED);
        UPSTREAM.workload = new Reply(403, "{}");
        assertDecision(forecast(450, NOW), Status.REJECTED, Reason.ACCESS_DENIED);
        UPSTREAM.setWorkload(new Workload(WORKLOAD, false, READY));
        Plan denied = assertDecision(forecast(450, NOW), Status.REJECTED, Reason.ACCESS_DENIED);
        assertThat(denied.expectedState()).isEqualTo(READY);
        UPSTREAM.setWorkload(new Workload(WORKLOAD, true, READY));
        UPSTREAM.policy = new Reply(404, "{}");
        assertDecision(forecast(450, NOW), Status.REJECTED, Reason.POLICY_NOT_FOUND);
        UPSTREAM.setPolicy(policy(100, 60, false));
        Plan disabled = assertDecision(forecast(450, NOW), Status.REJECTED, Reason.POLICY_DISABLED);
        assertThat(disabled.policy().settings().enabled()).isFalse();
        UPSTREAM.setPolicy(policy(0, 60, true));
        assertDecision(forecast(450, NOW), Status.REJECTED, Reason.INVALID_POLICY);
        UPSTREAM.setPolicy(policy(100, 60, true));
        assertDecision(forecast(180, NOW), Status.NO_ACTION, Reason.TARGET_ALREADY_MET);
        UPSTREAM.setWorkload(new Workload(WORKLOAD, true, new ReplicaState(2, 1)));
        assertDecision(forecast(450, NOW), Status.NO_ACTION, Reason.WORKLOAD_NOT_READY);
        assertThat(rows()).isEqualTo(9);
        verifyNoInteractions(publisher);
    }

    @Test
    void acceptsOutcomesInEitherOrderRejectsConflictsAndUsesLatestSuccessTimestamp() throws Exception {
        Plan first = createConfirmedPlan();
        Plan second = createConfirmedPlan();
        UUID firstOp = UUID.randomUUID();
        UUID secondOp = UUID.randomUUID();
        now.set(NOW.plusSeconds(3));
        send("execution.started", started(second, secondOp));
        awaitStatus(second.planId(), Status.EXECUTING);
        var newer = completed(second, secondOp, NOW.plusSeconds(2));
        send("execution.completed", newer);
        awaitStatus(second.planId(), Status.COMPLETED);

        var older = completed(first, firstOp, NOW.plusSeconds(1));
        send("execution.completed", older);
        awaitStatus(first.planId(), Status.COMPLETED);
        send("execution.started", started(first, firstOp));
        send("execution.completed", older);
        send("execution.completed", completed(first, firstOp, NOW.plusSeconds(1)));
        await(() -> receipts() == 7);
        assertThat(store.get(first.planId()).orElseThrow().status()).isEqualTo(Status.COMPLETED);
        assertThat(store.latestSuccess(WORKLOAD.workloadId())).isEqualTo(NOW.plusSeconds(2));

        send("execution.completed", completed(first, firstOp, NOW.plusSeconds(3)));
        receive(OUTCOMES + ".dlq");
        send("execution.started", started(first, UUID.randomUUID()));
        receive(OUTCOMES + ".dlq");
        assertThat(store.get(first.planId()).orElseThrow().completedAt()).isEqualTo(NOW.plusSeconds(1));

        now.set(NOW.plusSeconds(62).minusNanos(1));
        assertDecision(forecast(450, now.get()), Status.NO_ACTION, Reason.COOLDOWN_ACTIVE);
        now.set(NOW.plusSeconds(62));
        assertThat(createConfirmedPlan().status()).isEqualTo(Status.PLANNED);
    }

    @Test
    void acceptsFailureWithoutStartAndRejectsInvalidOutcomeIdentities() throws Exception {
        Plan plan = createConfirmedPlan();
        UUID operationId = UUID.randomUUID();
        var wrongTarget = new Terminal(operationId, plan.planId(), WORKLOAD, 4, null, NOW, Reason.PLAN_EXPIRED);
        send("execution.failed", outcome(plan.correlationId(), "ExecutionFailed", wrongTarget));
        receive(OUTCOMES + ".dlq");
        var missing = new Terminal(operationId, UUID.randomUUID(), WORKLOAD, 5, null, NOW, Reason.PLAN_EXPIRED);
        send("execution.failed", outcome(plan.correlationId(), "ExecutionFailed", missing));
        receive(OUTCOMES + ".dlq");
        var invalidWorkload = new WorkloadIdentity(WORKLOAD.workloadId(), UUID.randomUUID(), WORKLOAD.applicationId(),
                WORKLOAD.namespace(), WORKLOAD.deploymentName(), "other-cluster");
        var wrongIdentity = new Terminal(operationId, plan.planId(), invalidWorkload, 5, null, NOW, Reason.PLAN_EXPIRED);
        send("execution.failed", outcome(plan.correlationId(), "ExecutionFailed", wrongIdentity));
        receive(OUTCOMES + ".dlq");
        var failure = new Terminal(operationId, plan.planId(), WORKLOAD, 5, null, NOW, Reason.START_PUBLICATION_FAILED);
        send("execution.failed", outcome(UUID.randomUUID(), "ExecutionFailed", failure));
        receive(OUTCOMES + ".dlq");
        assertThat(store.get(plan.planId()).orElseThrow().status()).isEqualTo(Status.PLANNED);
        send("execution.failed", outcome(plan.correlationId(), "ExecutionFailed", failure));
        awaitStatus(plan.planId(), Status.FAILED);
        assertThat(store.get(plan.planId()).orElseThrow().reason()).isEqualTo(Reason.START_PUBLICATION_FAILED);
        assertThat(store.latestSuccess(WORKLOAD.workloadId())).isNull();
    }

    @Test
    void rejectsImmutableConflictsAndMalformedMessagesWithoutAnotherDecision() throws Exception {
        var first = forecastEvent(forecast(450, NOW));
        send("forecast.created", first);
        receive(PLANS);
        var changedEvent = new Envelope<>(first.eventId(), first.correlationId(), 1, first.eventType(),
                NOW.plusNanos(1), first.payload());
        send("forecast.created", changedEvent);
        receive(FORECASTS + ".dlq");
        Forecast original = first.payload();
        var altered = new Forecast(original.forecastId(), original.correlationId(), original.workload(), original.model(),
                original.topology(), original.windowStart(), original.windowEnd(), new Prediction(200.0, 50.0, 1000.0),
                original.generatedAt(), original.targetAt(), original.validUntil());
        send("forecast.created", forecastEvent(altered));
        receive(FORECASTS + ".dlq");
        send("forecast.created", Map.of("eventType", "ForecastCreated", "schemaVersion", 2));
        receive(FORECASTS + ".dlq");
        assertThat(rows()).isEqualTo(1);
        assertThat(receipts()).isEqualTo(1);
        assertThat(UPSTREAM.calls()).isEqualTo(3);
    }

    @Test
    void expiresDefinitelyUnpublishedPlansBeforeSendOrAfterRealMandatoryReturnAtBoundary() throws Exception {
        var alreadyDecided = forecastEvent(forecast(450, NOW));
        Plan decision = new DecisionEngine().decide(alreadyDecided.payload(), policy(100, 60, true), READY, null, NOW);
        store.saveDecision(alreadyDecided, decision);
        now.set(decision.expiresAt());
        send("forecast.created", alreadyDecided);
        awaitStatus(decision.planId(), Status.EXPIRED);
        verifyNoInteractions(publisher);
        assertThat(UPSTREAM.calls()).isZero();

        Binding binding = executionBinding();
        admin.removeBinding(binding);
        try {
            var event = forecastEvent(forecast(450, now.get()));
            doAnswer(call -> {
                Object result = call.callRealMethod();
                assertThat(result).isEqualTo(NOT_DELIVERED);
                now.set(now.get().plusSeconds(30));
                return result;
            }).when(publisher).send(anyString());
            send("forecast.created", event);
            Plan expired = awaitPlan(event.correlationId(), Status.EXPIRED);
            assertThat(expired.publicationState()).isEqualTo(PublicationState.NOT_SENT);
            assertThat(expired.reason()).isEqualTo(Reason.PLAN_EXPIRED);
            assertThat(expired.completedAt()).isEqualTo(expired.expiresAt());
            verify(publisher, times(1)).send(anyString());
            assertThat(rabbit.receive(FORECASTS + ".dlq", 200)).isNull();
        } finally {
            admin.declareBinding(binding);
        }
    }

    @Test
    void retainsStickyUncertaintyAndReplaysTheIdenticalExpiredEventAfterExhaustion() throws Exception {
        var event = forecastEvent(forecast(450, NOW));
        var sent = new ArrayList<String>();
        doAnswer(call -> {
            sent.add(call.getArgument(0));
            if (sent.size() == 1) {
                now.set(NOW.plusSeconds(30));
                return UNCERTAIN;
            }
            if (sent.size() <= 5) {
                return NOT_DELIVERED;
            }
            return call.callRealMethod();
        }).when(publisher).send(anyString());
        send("forecast.created", event);
        Message dead = receive(FORECASTS + ".dlq");
        Plan plan = awaitPlan(event.correlationId(), Status.PLANNED);
        assertThat(plan.publicationState()).isEqualTo(PublicationState.UNCERTAIN);
        verify(publisher, times(3)).send(anyString());
        assertThat(UPSTREAM.calls()).isEqualTo(3);

        send("execution.completed", completed(plan, UUID.randomUUID(), NOW.plusSeconds(29)));
        awaitStatus(plan.planId(), Status.COMPLETED);
        assertThat(store.get(plan.planId()).orElseThrow().publicationState()).isEqualTo(PublicationState.UNCERTAIN);

        // Requeue the original body with the broker before resuming the listener.
        var listener = listeners.getListenerContainer("planning-forecasts");
        listener.stop();
        try {
            rabbit.execute(channel -> {
                var properties = new com.rabbitmq.client.AMQP.BasicProperties.Builder()
                        .contentType("application/json").deliveryMode(2).build();
                channel.basicPublish(EVENTS, "forecast.created", properties, dead.getBody());
                var delivery = channel.basicGet(FORECASTS, false);
                assertThat(delivery).isNotNull();
                channel.basicNack(delivery.getEnvelope().getDeliveryTag(), false, true);
                return null;
            });
        } finally {
            listener.start();
        }
        Message routed = receive(PLANS);
        await(() -> store.get(plan.planId()).orElseThrow().publicationState() == PublicationState.CONFIRMED);
        assertThat(sent).hasSize(6).containsOnly(new String(routed.getBody(), java.nio.charset.StandardCharsets.UTF_8));
        assertThat(UPSTREAM.calls()).isEqualTo(3);
        assertThat(rows()).isEqualTo(1);
        assertThat(store.get(plan.planId()).orElseThrow().status()).isEqualTo(Status.COMPLETED);
    }

    @Test
    void retriesUnavailableInputThreeTimesThenDeadLettersWithoutDecision() throws Exception {
        UPSTREAM.workload = new Reply(503, "{}");
        send("forecast.created", forecastEvent(forecast(450, NOW)));
        receive(FORECASTS + ".dlq");
        assertThat(UPSTREAM.calls()).isEqualTo(3);
        assertThat(rows()).isZero();
        verifyNoInteractions(publisher);
    }

    private Plan assertDecision(Forecast forecast, Status status, Reason reason) throws Exception {
        send("forecast.created", forecastEvent(forecast));
        Plan plan = awaitPlan(forecast.correlationId(), status);
        assertThat(plan.reason()).isEqualTo(reason);
        return plan;
    }

    private Plan createConfirmedPlan() throws Exception {
        var event = forecastEvent(forecast(450, now.get()));
        send("forecast.created", event);
        receive(PLANS);
        await(() -> store.search(event.correlationId(), null).getFirst().publicationState() == PublicationState.CONFIRMED);
        return store.search(event.correlationId(), null).getFirst();
    }

    private void awaitStatus(UUID planId, Status status) throws Exception {
        await(() -> store.get(planId).orElseThrow().status() == status);
    }

    private Plan awaitPlan(UUID correlationId, Status status) throws Exception {
        await(() -> store.search(correlationId, null).stream().anyMatch(plan -> plan.status() == status));
        return store.search(correlationId, null).getFirst();
    }

    private static Envelope<Started> started(Plan plan, UUID operationId) {
        return outcome(plan.correlationId(), "ExecutionStarted",
                new Started(operationId, plan.planId(), WORKLOAD, NOW));
    }

    private static Envelope<Terminal> completed(Plan plan, UUID operationId, Instant completedAt) {
        return outcome(plan.correlationId(), "ExecutionCompleted", new Terminal(operationId, plan.planId(), WORKLOAD,
                5, new ReplicaState(5, 5), completedAt, null));
    }

    private static <T> Envelope<T> outcome(UUID correlationId, String type, T body) {
        return new Envelope<>(UUID.randomUUID(), correlationId, 1, type, NOW, body);
    }

    private void send(String key, Object event) throws Exception {
        MessageProperties properties = new MessageProperties();
        properties.setContentType("application/json");
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        rabbit.send(EVENTS, key, new Message(json.writeValueAsBytes(event), properties));
    }

    private Message receive(String queue) {
        Message message = rabbit.receive(queue, 8000);
        assertThat(message).as("message from %s", queue).isNotNull();
        return message;
    }

    private int rows() {
        return db.queryForObject("select count(*) from resource_plan", Integer.class);
    }

    private int receipts() {
        return db.queryForObject("select count(*) from planning_event_receipt", Integer.class);
    }

    private void declareExecutionDestination() {
        admin.declareQueue(QueueBuilder.durable(PLANS).deadLetterExchange(DLX).deadLetterRoutingKey(PLANS).build());
        var dead = QueueBuilder.durable(PLANS + ".dlq").build();
        admin.declareQueue(dead);
        admin.declareBinding(executionBinding());
        admin.declareBinding(BindingBuilder.bind(dead).to(new org.springframework.amqp.core.DirectExchange(DLX)).with(PLANS));
    }

    private static Binding executionBinding() {
        return BindingBuilder.bind(QueueBuilder.durable(PLANS).build()).to(new TopicExchange(EVENTS)).with(PLAN_CREATED);
    }

    private void assertTopology() {
        rabbit.execute(channel -> {
            channel.exchangeDeclare(EVENTS, "topic", true);
            channel.exchangeDeclare(DLX, "direct", true);
            for (String main : List.of(FORECASTS, OUTCOMES, PLANS)) {
                var declared = channel.queueDeclare(main, true, false, false,
                        Map.of("x-dead-letter-exchange", DLX, "x-dead-letter-routing-key", main));
                assertThat(declared.getConsumerCount()).isEqualTo(main.equals(PLANS) ? 0 : 1);
                channel.queueDeclare(main + ".dlq", true, false, false, Map.of());
            }
            return null;
        });
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + 8_000_000_000L;
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("message processing deadline").isLessThan(deadline);
            Thread.sleep(20);
        }
    }

    private record Reply(int status, String body) {
    }

    private static final class TestUpstream {
        final HttpServer server;
        final java.util.concurrent.atomic.AtomicInteger count = new java.util.concurrent.atomic.AtomicInteger();
        volatile Reply workload;
        volatile Reply topology;
        volatile Reply policy;
        ObjectMapper json;

        TestUpstream() {
            try {
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                server.createContext("/", exchange -> {
                    try (exchange) {
                        count.incrementAndGet();
                        String path = exchange.getRequestURI().getPath();
                        Reply result;
                        if (path.equals("/api/v1/workloads/" + WORKLOAD.workloadId())) {
                            result = workload;
                        } else if (path.equals("/api/v1/applications/" + WORKLOAD.applicationId() + "/topology")) {
                            result = topology;
                        } else if (path.equals("/api/v1/policies/" + WORKLOAD.workloadId())) {
                            result = policy;
                        } else {
                            result = new Reply(404, "{}");
                        }
                        byte[] body = result.body().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                        exchange.getResponseHeaders().set("Content-Type", "application/json");
                        exchange.sendResponseHeaders(result.status(), body.length);
                        exchange.getResponseBody().write(body);
                    }
                });
                server.start();
            } catch (IOException error) {
                throw new IllegalStateException(error);
            }
        }

        void reset(ObjectMapper mapper) {
            this.json = mapper;
            count.set(0);
            setWorkload(new Workload(WORKLOAD, true, READY));
            topology = reply(TOPOLOGY);
            setPolicy(policy(100, 60, true));
        }

        int calls() {
            return count.get();
        }

        void setWorkload(Workload value) {
            workload = reply(value);
        }

        void setPolicy(Policy value) {
            policy = reply(value);
        }

        private Reply reply(Object value) {
            try {
                return new Reply(200, json.writeValueAsString(value));
            } catch (IOException error) {
                throw new IllegalStateException(error);
            }
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }
    }
}
