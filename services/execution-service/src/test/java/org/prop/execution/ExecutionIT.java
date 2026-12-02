package org.prop.execution;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.prop.execution.application.ExecutionWorkflow;
import org.prop.execution.application.ReadinessCheck.Sleeper;
import org.prop.execution.domain.ResourcePlan;
import org.prop.execution.integration.messaging.ConfirmedOutcomePublisher;
import org.prop.execution.persistence.OperationStore;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.Queue;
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
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.prop.execution.ExecutionFixtures.*;
import static org.prop.execution.config.ExecutionAmqpConfiguration.*;
import static org.prop.execution.domain.ExecutionTypes.*;
import static org.prop.execution.integration.messaging.ExecutionEvents.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class ExecutionIT {

    private static final String OUTCOMES = "planning.execution";
    private static final String DEAD = PLANS + ".dlq";
    private static final ExecutionUpstream UPSTREAM = new ExecutionUpstream();

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(DockerImageName.parse(
            // ADR-017 PostgreSQL 17.12, using Testcontainers' digest-only syntax.
            "postgres@sha256:97fb53376be3e4fb1a8a61421daa69dcc3bf2fa39bda3259f5245f9a455af1a9"))
            .withDatabaseName("execution_db");

    @Container
    private static final RabbitMQContainer BROKER = new RabbitMQContainer(DockerImageName.parse(
            // ADR-017 RabbitMQ 4.4.1 Management.
            "rabbitmq@sha256:d74949457982b2e9d353f8c983f6b490b3b19b83c75209761c338df4c886fc52"));

    private final AtomicReference<Instant> now = new AtomicReference<>();
    @MockitoBean private Clock clock;
    @MockitoBean private Sleeper sleeper;
    @MockitoSpyBean private ConfirmedOutcomePublisher publisher;
    @Autowired private OperationStore store;
    @Autowired private ExecutionWorkflow workflow;
    @Autowired private RabbitTemplate rabbit;
    @Autowired private RabbitAdmin admin;
    @Autowired private RabbitListenerEndpointRegistry listeners;
    @Autowired private JdbcTemplate db;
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
        properties.add("prop.kubernetes.base-url", UPSTREAM::baseUrl);
    }

    @BeforeEach
    void resetFixtures() throws Exception {
        now.set(NOW);
        when(clock.instant()).thenAnswer(ignored -> now.get());
        doAnswer(call -> {
            Duration duration = call.getArgument(0);
            now.updateAndGet(instant -> instant.plus(duration));
            return null;
        }).when(sleeper).pause(any());
        UPSTREAM.reset(json);
        admin.declareQueue(QueueBuilder.durable(OUTCOMES).deadLetterExchange(DLX).deadLetterRoutingKey(OUTCOMES).build());
        var dead = QueueBuilder.durable(OUTCOMES + ".dlq").build();
        admin.declareQueue(dead);
        admin.declareBinding(BindingBuilder.bind(dead).to(new org.springframework.amqp.core.DirectExchange(DLX)).with(OUTCOMES));
        admin.declareBinding(outcomeBinding("execution.*"));
        for (String queue : List.of(PLANS, DEAD, OUTCOMES, OUTCOMES + ".dlq")) {
            admin.purgeQueue(queue, false);
        }
        db.update("delete from execution_event_receipt");
        db.update("delete from scaling_operation");
        db.update("delete from execution_forecast_snapshot");
    }

    @AfterAll
    static void closeFixture() { UPSTREAM.close(); }

    @Test
    void scalesUpWithVersionOnlyPolicyChangeAndPublishesApprovedWireContracts() throws Exception {
        var plan = plan(NOW, 2, 5);
        UPSTREAM.policy(WORKLOAD.workloadId(), policy(WORKLOAD, 2, true, 60));
        doAnswer(call -> {
            Outgoing message = call.getArgument(0);
            if (message.routingKey().equals("execution.started")) {
                assertThat(UPSTREAM.writes()).isZero();
                assertThat(operation(plan).status()).isEqualTo(Status.ACTIVE);
                assertThat(operation(plan).observedState()).isEqualTo(READY);
            } else {
                assertThat(operation(plan).status()).isEqualTo(Status.COMPLETED);
            }
            return call.callRealMethod();
        }).when(publisher).send(any());
        var input = event(plan);
        send(input);
        JsonNode start = outcome("ExecutionStarted");
        JsonNode completed = outcome("ExecutionCompleted");
        await(() -> confirmed(plan));

        assertThat(start.size()).isEqualTo(6);
        assertThat(start.path("schemaVersion").asInt()).isEqualTo(1);
        assertThat(start.path("correlationId").asText()).isEqualTo(plan.correlationId().toString());
        assertThat(start.path("occurredAt").asText()).isEqualTo(NOW.toString());
        assertThat(start.path("payload").size()).isEqualTo(4);
        assertThat(start.at("/payload/planId").asText()).isEqualTo(plan.planId().toString());
        assertThat(start.at("/payload/workload/workloadId").asText()).isEqualTo(WORKLOAD.workloadId().toString());
        assertThat(start.at("/payload/startedAt")).isEqualTo(start.path("occurredAt"));
        assertThat(completed.path("payload").size()).isEqualTo(7);
        assertThat(completed.at("/payload/operationId")).isEqualTo(start.at("/payload/operationId"));
        assertThat(completed.at("/payload/targetReplicas").asInt()).isEqualTo(5);
        assertThat(completed.at("/payload/observedState/desiredReplicas").asInt()).isEqualTo(5);
        assertThat(completed.at("/payload/observedState/readyReplicas").asInt()).isEqualTo(5);
        assertThat(completed.at("/payload/reason").isNull()).isTrue();
        assertThat(completed.at("/payload/completedAt")).isEqualTo(completed.path("occurredAt"));
        assertThat(completed.path("eventId")).isNotEqualTo(start.path("eventId"));
        assertThat(UPSTREAM.lastTarget).isEqualTo(5);
        assertThat(UPSTREAM.writes()).isEqualTo(1);
        assertThat(UPSTREAM.reads()).isEqualTo(3);
        assertThat(db.queryForObject("select success from flyway_schema_history where version='1'", Boolean.class)).isTrue();

        var reordered = json.createObjectNode();
        for (String field : List.of("payload", "occurredAt", "eventType", "schemaVersion", "correlationId", "eventId")) {
            reordered.set(field, json.valueToTree(input).get(field));
        }
        send(reordered);
        send(event(plan));
        await(() -> receipts() == 2);
        assertThat(rabbit.receive(OUTCOMES, 250)).isNull();
        assertThat(UPSTREAM.writes()).isEqualTo(1);
        assertThat(UPSTREAM.reads()).isEqualTo(3);
        verify(publisher, times(2)).send(any());
        UUID id = operation(plan).operationId();
        mvc.perform(get("/api/v1/operations/{id}", id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
        mvc.perform(get("/api/v1/operations").param("planId", plan.planId().toString())
                        .param("workloadId", WORKLOAD.workloadId().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));

        assertThatThrownBy(() -> db.update("""
                insert into scaling_operation(operation_id, plan_id, workload_id, delivery_owner, plan_snapshot,
                    target_replicas, status, stage, created_at, publication)
                select ?, plan_id, workload_id, delivery_owner, plan_snapshot, target_replicas,
                    'ACTIVE', 'RESERVED', created_at, 'NOT_SENT' from scaling_operation where plan_id = ?
                """, UUID.randomUUID(), plan.planId())).isInstanceOf(DataIntegrityViolationException.class);
        rabbit.execute(channel -> {
            channel.exchangeDeclare(EVENTS, "topic", true);
            channel.exchangeDeclare(DLX, "direct", true);
            assertThat(channel.queueDeclare(PLANS, true, false, false,
                    Map.of("x-dead-letter-exchange", DLX, "x-dead-letter-routing-key", PLANS)).getConsumerCount())
                    .isEqualTo(1);
            channel.queueDeclare(DEAD, true, false, false, Map.of());
            return null;
        });
    }

    @Test
    void scalesDownAndContinuesPollingWhenPlanExpiresAfterMutation() throws Exception {
        UPSTREAM.state(WORKLOAD, new ReplicaState(5, 5));
        var plan = plan(NOW.minusSeconds(29), 5, 2);
        send(event(plan));
        outcome("ExecutionStarted");
        outcome("ExecutionCompleted");
        assertThat(now.get()).isAfter(plan.expiresAt());
        assertThat(operation(plan).observedState()).isEqualTo(new ReplicaState(2, 2));
        assertThat(UPSTREAM.writes()).isEqualTo(1);
        assertThat(UPSTREAM.lastTarget).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"expired", "missingWorkload", "denied", "unregisteredIdentity", "missingPolicy",
            "disabledPolicy", "changedPolicy", "targetBounds", "stateChanged", "unstable", "cooldown"})
    void rejectsInvalidExecutionBeforeStart(String scenario) throws Exception {
        var plan = switch (scenario) {
            case "expired" -> plan(NOW.minusSeconds(30), 2, 5);
            case "targetBounds" -> plan(NOW, 2, 11);
            default -> plan(NOW, 2, 5);
        };
        Reason reason = switch (scenario) {
            case "expired" -> Reason.PLAN_EXPIRED;
            case "missingWorkload" -> { UPSTREAM.workloadStatus = 404; yield Reason.WORKLOAD_NOT_REGISTERED; }
            case "denied" -> { UPSTREAM.workloadStatus = 403; yield Reason.ACCESS_DENIED; }
            case "unregisteredIdentity" -> {
                var identity = new Identity(WORKLOAD.workloadId(), UUID.randomUUID(), WORKLOAD.applicationId(),
                        WORKLOAD.namespace(), WORKLOAD.deploymentName(), "other-cluster");
                UPSTREAM.workload(WORKLOAD.workloadId(), new Workload(identity, true, READY));
                yield Reason.WORKLOAD_NOT_REGISTERED;
            }
            case "missingPolicy" -> { UPSTREAM.policyStatus = 404; yield Reason.POLICY_NOT_FOUND; }
            case "disabledPolicy" -> {
                UPSTREAM.policy(WORKLOAD.workloadId(), policy(WORKLOAD, 2, false, 60));
                yield Reason.POLICY_DISABLED;
            }
            case "changedPolicy" -> {
                UPSTREAM.policy(WORKLOAD.workloadId(), policy(WORKLOAD, 2, true, 30));
                yield Reason.POLICY_CHANGED;
            }
            case "targetBounds" -> Reason.INVALID_FORECAST;
            case "stateChanged" -> { UPSTREAM.state(WORKLOAD, new ReplicaState(3, 3)); yield Reason.STATE_CHANGED; }
            case "unstable" -> { UPSTREAM.state(WORKLOAD, new ReplicaState(2, 1)); yield Reason.WORKLOAD_NOT_READY; }
            case "cooldown" -> {
                send(event(plan(NOW, 2, 5)));
                outcome("ExecutionStarted");
                outcome("ExecutionCompleted");
                UPSTREAM.state(WORKLOAD, READY);
                yield Reason.COOLDOWN_ACTIVE;
            }
            default -> throw new IllegalStateException(scenario);
        };
        send(event(plan));
        JsonNode failed = outcome("ExecutionFailed");
        assertThat(failed.at("/payload/reason").asText()).isEqualTo(reason.name());
        assertThat(operation(plan).reason()).isEqualTo(reason);
        assertThat(UPSTREAM.writes()).isEqualTo(scenario.equals("cooldown") ? 1 : 0);
        if (scenario.equals("expired")) {
            assertThat(UPSTREAM.infrastructureReads()).isZero();
        }
        assertThat(active()).isZero();
    }

    @Test
    void expiresWhenStartConfirmationReachesTheDeadline() throws Exception {
        var plan = plan(NOW, 2, 5);
        doAnswer(call -> {
            boolean published = (boolean) call.callRealMethod();
            if (((Outgoing) call.getArgument(0)).routingKey().equals("execution.started")) {
                assertThat(published).isTrue();
                now.set(plan.expiresAt());
            }
            return published;
        }).when(publisher).send(any());
        send(event(plan));
        outcome("ExecutionStarted");
        assertThat(outcome("ExecutionFailed").at("/payload/reason").asText()).isEqualTo("PLAN_EXPIRED");
        assertThat(UPSTREAM.writes()).isZero();
        assertThat(active()).isZero();
    }

    @Test
    void readinessTimeoutPreservesLastObservedStateWithoutRollback() throws Exception {
        UPSTREAM.readyAfter = Integer.MAX_VALUE;
        var plan = plan(NOW, 2, 5);
        send(event(plan));
        outcome("ExecutionStarted");
        assertThat(outcome("ExecutionFailed").at("/payload/reason").asText()).isEqualTo("READINESS_TIMEOUT");
        assertThat(operation(plan).completedAt()).isEqualTo(NOW.plusSeconds(15));
        assertThat(operation(plan).observedState()).isEqualTo(new ReplicaState(5, 2));
        assertThat(UPSTREAM.state(WORKLOAD)).isEqualTo(new ReplicaState(5, 2));
        assertThat(UPSTREAM.writes()).isEqualTo(1);
        assertThat(active()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"REJECT", "DISCONNECT"})
    void classifiesMutationFailureAndTerminalRetryNeverRepeatsThePut(String fault) throws Exception {
        UPSTREAM.mutation = ExecutionUpstream.Mutation.valueOf(fault);
        var plan = plan(NOW, 2, 5);
        var failedAttempts = new CopyOnWriteArrayList<String>();
        doAnswer(call -> {
            Outgoing message = call.getArgument(0);
            if (message.routingKey().equals("execution.failed")) {
                failedAttempts.add(message.json());
                if (failedAttempts.size() == 1) {
                    return false;
                }
            }
            return call.callRealMethod();
        }).when(publisher).send(any());
        send(event(plan));
        outcome("ExecutionStarted");
        var failed = outcome("ExecutionFailed");
        await(() -> confirmed(plan));
        Reason reason = fault.equals("REJECT") ? Reason.SCALING_REQUEST_FAILED : Reason.SCALING_RESULT_UNKNOWN;
        assertThat(failed.at("/payload/reason").asText()).isEqualTo(reason.name());
        assertThat(operation(plan).observedState()).isEqualTo(READY);
        assertThat(UPSTREAM.writes()).isEqualTo(1);
        assertThat(UPSTREAM.reads()).isEqualTo(1);
        assertThat(UPSTREAM.state(WORKLOAD).desiredReplicas()).isEqualTo(fault.equals("REJECT") ? 2 : 5);
        assertThat(failedAttempts).hasSize(2).containsOnly(failedAttempts.getFirst());
        assertThat(active()).isZero();
    }

    @Test
    void unroutedStartIsAttemptedOnceAndExhaustedTerminalReplayUsesOriginalEvent() throws Exception {
        var input = event(plan(NOW, 2, 5));
        var plan = input.payload();
        admin.removeBinding(outcomeBinding("execution.*"));
        List<String> attempts = new CopyOnWriteArrayList<>();
        doAnswer(call -> {
            Outgoing message = call.getArgument(0);
            attempts.add(message.json());
            if (message.routingKey().equals("execution.failed") && attempts.size() >= 5 && attempts.size() <= 6) {
                return false;
            }
            return call.callRealMethod();
        }).when(publisher).send(any());
        Message dead;
        try {
            send(input);
            dead = receive(DEAD);
            assertThat(operation(plan).reason()).isEqualTo(Reason.START_PUBLICATION_FAILED);
            assertThat(active()).isZero();
            assertThat(attempts).hasSize(4);
            assertThat(UPSTREAM.writes()).isZero();
            assertThat(UPSTREAM.state(WORKLOAD)).isEqualTo(READY);
        } finally {
            admin.declareBinding(outcomeBinding("execution.*"));
        }
        now.set(plan.expiresAt());
        requeue(dead);
        var failed = outcome("ExecutionFailed");
        await(() -> confirmed(plan));
        assertThat(failed.at("/payload/reason").asText()).isEqualTo("START_PUBLICATION_FAILED");
        assertThat(attempts).hasSize(7);
        assertThat(attempts.subList(1, 7)).containsOnly(attempts.get(1));
        assertThat(json.readTree(attempts.get(1))).isEqualTo(failed);
        assertThat(UPSTREAM.infrastructureReads()).isEqualTo(1);
        assertThat(UPSTREAM.reads()).isEqualTo(1);
        assertThat(UPSTREAM.writes()).isZero();
        var independentRead = RestClient.create(UPSTREAM.baseUrl()).get()
                .uri("/stub/v1/clusters/{clusterRef}/deployments/{namespace}/{name}", WORKLOAD.clusterRef(),
                        WORKLOAD.namespace(), WORKLOAD.deploymentName())
                .retrieve().body(JsonNode.class);
        assertThat(independentRead).isNotNull();
        assertThat(independentRead.path("desiredReplicas").asInt()).isEqualTo(READY.desiredReplicas());
        assertThat(independentRead.path("readyReplicas").asInt()).isEqualTo(READY.readyReplicas());
    }

    @Test
    void exhaustedTransientRevalidationPublishesFailureOnThirdAttempt() throws Exception {
        UPSTREAM.policyStatus = 503;
        var plan = plan(NOW, 2, 5);
        send(event(plan));
        assertThat(outcome("ExecutionFailed").at("/payload/reason").asText()).isEqualTo("DEPENDENCY_UNAVAILABLE");
        assertThat(UPSTREAM.infrastructureReads()).isEqualTo(3);
        verify(publisher, times(1)).send(any());
        assertThat(UPSTREAM.writes()).isZero();
        assertThat(active()).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void ownerRetryHonorsPersistedSideEffectIntent(boolean mutationIntent) throws Exception {
        var event = event(plan(NOW, 2, 5));
        var plan = event.payload();
        UUID owner = UUID.randomUUID();
        UUID id = store.create(event, owner, null).operationId();
        assertThat(store.beginStart(plan, id, owner, READY)).isPresent();
        if (mutationIntent) {
            assertThat(store.beginMutation(plan, id, owner)).isTrue();
            UPSTREAM.state(WORKLOAD, new ReplicaState(5, 2));
        }
        workflow.process(event, owner, false);
        Reason expected = mutationIntent ? Reason.SCALING_RESULT_UNKNOWN : Reason.START_PUBLICATION_FAILED;
        assertThat(outcome("ExecutionFailed").at("/payload/reason").asText()).isEqualTo(expected.name());
        verify(publisher, times(1)).send(any());
        assertThat(UPSTREAM.infrastructureReads()).isZero();
        assertThat(UPSTREAM.writes()).isZero();
        assertThat(active()).isZero();
        assertThatThrownBy(() -> store.finish(plan, id, owner, null, new ReplicaState(5, 5)))
                .hasRootCauseInstanceOf(IllegalStateException.class);
        assertThat(operation(plan).reason()).isEqualTo(expected);
    }

    @Test
    void concurrentReservationsPersistIndependentConflictAndActiveDuplicateIsAcked() throws Exception {
        var first = event(plan(NOW, 2, 5));
        var second = event(plan(NOW, 2, 6));
        var activePlan = new AtomicReference<UUID>();
        var release = new CountDownLatch(1);
        var entered = new CountDownLatch(1);
        doAnswer(call -> {
            Outgoing message = call.getArgument(0);
            if (message.routingKey().equals("execution.started")) {
                activePlan.set(UUID.fromString(json.readTree(message.json()).at("/payload/planId").asText()));
                entered.countDown();
                assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            }
            return call.callRealMethod();
        }).when(publisher).send(any());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var barrier = new CyclicBarrier(2);
            var a = executor.submit(() -> { barrier.await(5, TimeUnit.SECONDS); workflow.process(first, UUID.randomUUID(), false); return null; });
            var b = executor.submit(() -> { barrier.await(5, TimeUnit.SECONDS); workflow.process(second, UUID.randomUUID(), false); return null; });
            try {
                assertThat(entered.await(6, TimeUnit.SECONDS)).isTrue();
                JsonNode conflict = outcome("ExecutionFailed");
                assertThat(conflict.at("/payload/reason").asText()).isEqualTo("CONFLICT");
                assertThat(conflict.at("/payload/planId").asText()).isNotEqualTo(activePlan.get().toString());
                assertThat(active()).isEqualTo(1);
                ResourcePlan reserved = activePlan.get().equals(first.payload().planId()) ? first.payload() : second.payload();
                send(event(reserved));
                await(() -> receipts() == 3);
                assertThat(rabbit.receive(OUTCOMES, 250)).isNull();
                assertThat(active()).isEqualTo(1);
                assertThat(UPSTREAM.writes()).isZero();
            } finally {
                release.countDown();
            }
            a.get(10, TimeUnit.SECONDS);
            b.get(10, TimeUnit.SECONDS);
        }
        outcome("ExecutionStarted");
        outcome("ExecutionCompleted");
        assertThat(UPSTREAM.writes()).isEqualTo(1);
        assertThat(active()).isZero();
    }

    @Test
    void malformedAndImmutableConflictsReachDlqWhileClusterScopedMutationIsIsolated() throws Exception {
        Identity other = new Identity(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "shop",
                "order-service", "second-demo-cluster");
        UPSTREAM.register(other, READY);
        var input = event(plan(other, NOW, 2, 5, policy(other, 1, true, 60)));
        var plan = input.payload();
        send(input);
        outcome("ExecutionStarted");
        outcome("ExecutionCompleted");
        await(() -> confirmed(plan));
        assertThat(UPSTREAM.state(WORKLOAD)).isEqualTo(READY);
        assertThat(UPSTREAM.state(other)).isEqualTo(new ReplicaState(5, 5));

        send(new Envelope<>(input.eventId(), input.correlationId(), 1, input.eventType(), NOW.plusNanos(1), plan));
        receive(DEAD);
        var changed = new ResourcePlan(plan.planId(), plan.correlationId(), plan.forecast(), plan.policy(),
                plan.expectedState(), 6, plan.decision(), plan.warnings(), plan.createdAt(), plan.expiresAt());
        send(event(changed));
        receive(DEAD);
        send(new Envelope<>(UUID.randomUUID(), UUID.randomUUID(), 1, input.eventType(), NOW, plan));
        receive(DEAD);
        send(Map.of("schemaVersion", 99));
        receive(DEAD);
        assertThat(operation(plan).status()).isEqualTo(Status.COMPLETED);
        assertThat(operation(plan).targetReplicas()).isEqualTo(5);
        assertThat(UPSTREAM.writes()).isEqualTo(1);
        assertThat(receipts()).isEqualTo(1);
    }

    private void requeue(Message dead) {
        var listener = listeners.getListenerContainer("execution-plans");
        listener.stop();
        try {
            rabbit.execute(channel -> {
                var details = new com.rabbitmq.client.AMQP.BasicProperties.Builder()
                        .contentType("application/json").deliveryMode(2).build();
                channel.basicPublish(EVENTS, PLAN_CREATED, details, dead.getBody());
                var delivery = channel.basicGet(PLANS, false);
                assertThat(delivery).isNotNull();
                channel.basicNack(delivery.getEnvelope().getDeliveryTag(), false, true);
                return null;
            });
        } finally {
            listener.start();
        }
    }

    private static Binding outcomeBinding(String key) {
        return BindingBuilder.bind(new Queue(OUTCOMES)).to(new TopicExchange(EVENTS)).with(key);
    }

    private void send(Object event) throws Exception {
        var properties = new MessageProperties();
        properties.setContentType("application/json");
        rabbit.send(EVENTS, PLAN_CREATED, new Message(json.writeValueAsBytes(event), properties));
    }

    private JsonNode outcome(String type) throws Exception {
        Message message = receive(OUTCOMES);
        assertThat(message.getMessageProperties().getReceivedDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
        assertThat(message.getMessageProperties().getContentType()).isEqualTo("application/json");
        var event = json.readTree(message.getBody());
        assertThat(event.path("eventType").asText()).isEqualTo(type);
        if (!type.equals("ExecutionStarted")) {
            UUID planId = UUID.fromString(event.at("/payload/planId").asText());
            await(() -> confirmed(planId));
        }
        return event;
    }

    private Message receive(String queue) {
        Message message = rabbit.receive(queue, 8000);
        assertThat(message).as("message from %s", queue).isNotNull();
        return message;
    }

    private Operation operation(ResourcePlan plan) {
        return store.search(plan.planId(), null).getFirst();
    }

    private boolean confirmed(ResourcePlan plan) {
        return confirmed(plan.planId());
    }

    private boolean confirmed(UUID planId) {
        return "CONFIRMED".equals(db.queryForObject("select publication from scaling_operation where plan_id = ?",
                String.class, planId));
    }

    private int active() {
        return db.queryForObject("select count(*) from scaling_operation where status = 'ACTIVE'", Integer.class);
    }

    private int receipts() {
        return db.queryForObject("select count(*) from execution_event_receipt", Integer.class);
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(8).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("message processing deadline").isLessThan(deadline);
            Thread.sleep(20);
        }
    }
}
