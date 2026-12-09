package org.prop.planning.integration.messaging;

import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.prop.planning.application.InvalidEvent;
import org.prop.planning.application.DecisionEngine;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.prop.planning.PlanningFixtures.*;
import static org.prop.planning.config.PlanningAmqpConfiguration.*;
import static org.prop.planning.integration.messaging.PlanningEvents.*;
import static org.prop.planning.persistence.PlanStore.PublishResult.*;

class PlanningMessagingTest {

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void resourcePlanEventPolicyUsesOnlyTheApprovedWireFields() throws Exception {
        var decision = new DecisionEngine().decide(forecast(450, NOW), policy(100, 0, true), READY, null, NOW);
        var snapshot = json.readTree(json.writeValueAsBytes(ResourcePlanCreated.event(decision))).at("/payload/policy");
        assertThat(snapshot.properties()).extracting(java.util.Map.Entry::getKey)
                .containsExactlyInAnyOrder("workloadId", "policyId", "version", "settings");
    }

    @Test
    void validatesEnvelopeWithoutTypeHeaders() throws Exception {
        try (var validators = Validation.buildDefaultValidatorFactory()) {
            EventCodec codec = new EventCodec(json, validators.getValidator());
            var correct = forecastEvent(forecast(450, NOW));
            assertThat(codec.forecast(message(correct, "forecast.created"))).isEqualTo(correct);
            assertThatThrownBy(() -> codec.forecast(message(correct, "plan.created"))).isInstanceOf(InvalidEvent.class);
            var wrongCorrelation = new Envelope<>(correct.eventId(), UUID.randomUUID(), 1, correct.eventType(),
                    correct.occurredAt(), correct.payload());
            assertThatThrownBy(() -> codec.forecast(message(wrongCorrelation, "forecast.created")))
                    .isInstanceOf(InvalidEvent.class);
            var wrongSchema = new Envelope<>(correct.eventId(), correct.correlationId(), 2, correct.eventType(),
                    correct.occurredAt(), correct.payload());
            assertThatThrownBy(() -> codec.forecast(message(wrongSchema, "forecast.created")))
                    .isInstanceOf(InvalidEvent.class);
            var numericTime = json.<com.fasterxml.jackson.databind.node.ObjectNode>valueToTree(correct);
            numericTime.put("occurredAt", NOW.getEpochSecond());
            assertThatThrownBy(() -> codec.forecast(message(numericTime, "forecast.created")))
                    .isInstanceOf(InvalidEvent.class);
        }
    }

    @Test
    void delaysExactlyTwiceAndExhaustsAtThreeProcessingAttempts() {
        var backoffs = new ArrayList<Long>();
        var attempts = new AtomicInteger();
        DeliveryAttempts runner = new DeliveryAttempts(backoffs::add);
        assertThatThrownBy(() -> runner.process(() -> {
            attempts.incrementAndGet();
            throw new IllegalStateException();
        })).isInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThat(attempts).hasValue(3);
        assertThat(backoffs).containsExactly(250L, 500L);
    }

    @Test
    void routesInvalidEventDirectlyToDeadLetterWithoutRetry() {
        var backoffs = new ArrayList<Long>();
        var attempts = new AtomicInteger();
        assertThatThrownBy(() -> new DeliveryAttempts(backoffs::add).process(() -> {
            attempts.incrementAndGet();
            throw new InvalidEvent("Invalid identity.");
        })).isInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThat(attempts).hasValue(1);
        assertThat(backoffs).isEmpty();
    }

    @Test
    void usesOneSendPerCallAndDistinguishesReturnsNacksAndUncertainConfirms() {
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        var sequence = new AtomicInteger();
        doAnswer(call -> {
            Message message = call.getArgument(2);
            CorrelationData data = call.getArgument(3);
            assertThat(message.getMessageProperties().getDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
            assertThat(message.getMessageProperties().getContentType()).isEqualTo("application/json");
            switch (sequence.getAndIncrement()) {
                case 0 -> data.getFuture().complete(new CorrelationData.Confirm(true, null));
                case 1 -> {
                    data.setReturned(new ReturnedMessage(message, 312, "NO_ROUTE", EVENTS, PLAN_CREATED));
                    data.getFuture().complete(new CorrelationData.Confirm(true, null));
                }
                case 2 -> data.getFuture().complete(new CorrelationData.Confirm(false, null));
                default -> data.getFuture().complete(new CorrelationData.Confirm(false, "Connection shut down"));
            }
            return null;
        }).when(rabbit).send(eq(EVENTS), eq(PLAN_CREATED), any(Message.class), any(CorrelationData.class));
        ConfirmedPlanPublisher publisher = new ConfirmedPlanPublisher(rabbit);
        assertThat(publisher.send("{}")).isEqualTo(CONFIRMED);
        verify(rabbit).send(eq(EVENTS), eq(PLAN_CREATED), any(Message.class), any(CorrelationData.class));
        assertThat(publisher.send("{}")).isEqualTo(NOT_DELIVERED);
        assertThat(publisher.send("{}")).isEqualTo(NOT_DELIVERED);
        assertThat(publisher.send("{}")).isEqualTo(UNCERTAIN);
        assertThat(sequence).hasValue(4);
    }

    @Test
    void waitsThreeSecondsForEachConfirmWithoutRetriedSends() throws Exception {
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        CorrelationData attempt = mock(CorrelationData.class);
        @SuppressWarnings("unchecked")
        CompletableFuture<CorrelationData.Confirm> confirmation = mock(CompletableFuture.class);
        when(attempt.getFuture()).thenReturn(confirmation);
        when(confirmation.get(3, TimeUnit.SECONDS)).thenThrow(new TimeoutException());

        assertThat(new ConfirmedPlanPublisher(rabbit, () -> attempt).send("{}")).isEqualTo(UNCERTAIN);
        verify(confirmation).get(3, TimeUnit.SECONDS);
        verify(rabbit).send(eq(EVENTS), eq(PLAN_CREATED), any(Message.class), eq(attempt));
        verifyNoMoreInteractions(rabbit);
    }

    private Message message(Object event, String routingKey) throws Exception {
        MessageProperties properties = new MessageProperties();
        properties.setContentType("application/json");
        properties.setReceivedRoutingKey(routingKey);
        return new Message(json.writeValueAsBytes(event), properties);
    }
}
