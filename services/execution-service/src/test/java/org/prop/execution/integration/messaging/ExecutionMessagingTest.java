package org.prop.execution.integration.messaging;

import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.prop.execution.application.InvalidEvent;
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
import static org.prop.execution.ExecutionFixtures.*;
import static org.prop.execution.config.ExecutionAmqpConfiguration.*;
import static org.prop.execution.integration.messaging.ExecutionEvents.*;

class ExecutionMessagingTest {

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void validatesResourcePlanWithoutJavaTypeHeaders() throws Exception {
        var correct = event(plan(NOW, 2, 5));
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var codec = new PlanEventCodec(json, factory.getValidator());
            assertThat(codec.decode(message(correct, PLAN_CREATED))).isEqualTo(correct);
            assertThatThrownBy(() -> codec.decode(message(correct, "forecast.created"))).isInstanceOf(InvalidEvent.class);
            assertThatThrownBy(() -> codec.decode(message(new Envelope<>(correct.eventId(), UUID.randomUUID(), 1,
                    correct.eventType(), NOW, correct.payload()), PLAN_CREATED))).isInstanceOf(InvalidEvent.class);
            assertThatThrownBy(() -> codec.decode(message(new Envelope<>(correct.eventId(), correct.correlationId(), 2,
                    correct.eventType(), NOW, correct.payload()), PLAN_CREATED))).isInstanceOf(InvalidEvent.class);
        }
    }

    @Test
    void spendsExactlyThreeAttemptsIncludingInitialAndRejectsInvalidEventsImmediately() {
        var waits = new ArrayList<Long>();
        var last = new ArrayList<Boolean>();
        var runner = new DeliveryAttempts(waits::add);
        assertThatThrownBy(() -> runner.process(finalAttempt -> {
            last.add(finalAttempt);
            throw new IllegalStateException();
        })).isInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThat(last).containsExactly(false, false, true);
        assertThat(waits).containsExactly(250L, 500L);
        last.clear();
        waits.clear();
        assertThatThrownBy(() -> runner.process(finalAttempt -> {
            last.add(finalAttempt);
            throw new InvalidEvent("Invalid identity.");
        })).isInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThat(last).containsExactly(false);
        assertThat(waits).isEmpty();
    }

    @Test
    void positiveConfirmWithMandatoryReturnIsFailure() {
        var rabbit = mock(RabbitTemplate.class);
        doAnswer(call -> {
            Message msg = call.getArgument(2);
            CorrelationData data = call.getArgument(3);
            assertThat(msg.getMessageProperties().getDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
            assertThat(msg.getMessageProperties().getContentType()).isEqualTo("application/json");
            data.setReturned(new ReturnedMessage(msg, 312, "NO_ROUTE", EVENTS, "execution.started"));
            data.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).send(eq(EVENTS), eq("execution.started"), any(Message.class), any(CorrelationData.class));
        assertThat(new ConfirmedOutcomePublisher(rabbit).send(new Outgoing("execution.started", "{}"))).isFalse();
        verify(rabbit).send(eq(EVENTS), eq("execution.started"), any(Message.class), any(CorrelationData.class));
        verifyNoMoreInteractions(rabbit);
    }

    @Test
    void aPublishWaitsThreeSecondsWithOneSendAndNoNestedRetry() throws Exception {
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        CorrelationData data = mock(CorrelationData.class);
        @SuppressWarnings("unchecked")
        CompletableFuture<CorrelationData.Confirm> confirm = mock(CompletableFuture.class);
        when(data.getFuture()).thenReturn(confirm);
        when(confirm.get(3, TimeUnit.SECONDS)).thenThrow(new TimeoutException());
        assertThat(new ConfirmedOutcomePublisher(rabbit, () -> data).send(new Outgoing("execution.failed", "{}")))
                .isFalse();
        verify(rabbit).send(eq(EVENTS), eq("execution.failed"), any(Message.class), eq(data));
        verify(confirm).get(3, TimeUnit.SECONDS);
        verifyNoMoreInteractions(rabbit);
    }

    private Message message(Object event, String routingKey) throws Exception {
        var properties = new MessageProperties();
        properties.setContentType("application/json");
        properties.setReceivedRoutingKey(routingKey);
        return new Message(json.writeValueAsBytes(event), properties);
    }
}
