package org.prop.forecasting.integration.messaging;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.junit.jupiter.api.Test;
import org.prop.forecasting.application.ForecastProblem;
import org.prop.forecasting.domain.Forecast;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.prop.forecasting.ForecastUpstreams.eventPayload;
import static org.prop.forecasting.config.ForecastAmqpConfiguration.*;

class ForecastPublisherTest {

    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final List<Long> pauses = new ArrayList<>();
    private final List<Message> messages = new ArrayList<>();
    private final List<CorrelationData> attempts = new ArrayList<>();
    private final ForecastPublisher publisher = new ForecastPublisher(rabbit, json, pauses::add, CorrelationData::new);

    @Test
    void createsExactVersionedPersistentJsonEnvelopeOnRoutedConfirm() throws Exception {
        completeWith(BrokerAnswer.ACK);
        Forecast forecast = eventPayload();
        publisher.publish(forecast);

        assertThat(pauses).isEmpty();
        assertThat(messages).hasSize(1);
        Message sent = messages.getFirst();
        assertThat(sent.getMessageProperties().getContentType()).isEqualTo("application/json");
        assertThat(sent.getMessageProperties().getDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
        JsonNode message = json.readTree(sent.getBody());
        assertThat(message.size()).isEqualTo(6);
        assertThat(UUID.fromString(message.path("eventId").asText()).toString())
                .isEqualTo(sent.getMessageProperties().getMessageId());
        assertThat(message.path("correlationId").asText()).isEqualTo(forecast.correlationId().toString());
        assertThat(message.path("schemaVersion").intValue()).isEqualTo(1);
        assertThat(message.path("eventType").asText()).isEqualTo("ForecastCreated");
        assertThat(message.path("occurredAt").asText()).isEqualTo(forecast.generatedAt().toString());
        assertThat(message.path("payload")).isEqualTo(json.valueToTree(forecast));
    }

    @Test
    void exhaustsExactlyThreeStableSendsForReturnsAndNacks() {
        completeWith(BrokerAnswer.RETURN, BrokerAnswer.NACK, BrokerAnswer.RETURN);
        assertThatThrownBy(() -> publisher.publish(eventPayload())).isInstanceOfSatisfying(ForecastProblem.class,
                problem -> assertThat(problem.code()).isEqualTo("PUBLICATION_FAILED"));

        assertThat(pauses).containsExactly(250L, 500L);
        assertThat(messages).hasSize(3).allSatisfy(message -> {
            assertThat(message.getBody()).isEqualTo(messages.getFirst().getBody());
            assertThat(message.getMessageProperties().getMessageId())
                    .isEqualTo(messages.getFirst().getMessageProperties().getMessageId());
        });
        assertThat(attempts.stream().map(CorrelationData::getId)).doesNotHaveDuplicates();
        verify(rabbit, times(3)).send(eq(EVENTS_EXCHANGE), eq(FORECAST_ROUTING_KEY), any(Message.class),
                any(CorrelationData.class));
        verifyNoMoreInteractions(rabbit);
    }

    @Test
    void stopsAfterFirstRoutedConfirmEvenIfEarlierAttemptWasUncertain() {
        completeWith(BrokerAnswer.DISCONNECT, BrokerAnswer.ACK);
        publisher.publish(eventPayload());
        assertThat(pauses).containsExactly(250L);
        assertThat(messages).hasSize(2);
    }

    @Test
    void retainsUncertaintyFromDisconnectAcrossLaterDefinitiveFailures() {
        completeWith(BrokerAnswer.DISCONNECT, BrokerAnswer.NACK, BrokerAnswer.RETURN);
        assertThatThrownBy(() -> publisher.publish(eventPayload())).isInstanceOfSatisfying(ForecastProblem.class,
                problem -> assertThat(problem.code()).isEqualTo("PUBLICATION_UNCERTAIN"));
        assertThat(messages).hasSize(3);
    }

    @Test
    void confirmTimeoutIsThreeSecondsPerAttemptAndStaysUncertain() throws Exception {
        @SuppressWarnings("unchecked")
        CompletableFuture<CorrelationData.Confirm> timeout = mock(CompletableFuture.class);
        when(timeout.get(3, TimeUnit.SECONDS)).thenThrow(new TimeoutException());
        ForecastPublisher timedPublisher = new ForecastPublisher(rabbit, json, pauses::add, () -> {
            CorrelationData token = mock(CorrelationData.class);
            when(token.getFuture()).thenReturn(timeout);
            return token;
        });
        assertThatThrownBy(() -> timedPublisher.publish(eventPayload())).isInstanceOfSatisfying(ForecastProblem.class,
                problem -> assertThat(problem.code()).isEqualTo("PUBLICATION_UNCERTAIN"));
        verify(timeout, times(3)).get(3, TimeUnit.SECONDS);
        verify(rabbit, times(3)).send(eq(EVENTS_EXCHANGE), eq(FORECAST_ROUTING_KEY), any(Message.class),
                any(CorrelationData.class));
        assertThat(pauses).containsExactly(250L, 500L);
    }

    private void completeWith(BrokerAnswer... answers) {
        doAnswer(invocation -> {
            Message message = invocation.getArgument(2);
            CorrelationData attempt = invocation.getArgument(3);
            BrokerAnswer answer = answers[messages.size()];
            messages.add(message);
            attempts.add(attempt);
            if (answer == BrokerAnswer.DISCONNECT) {
                throw new AmqpConnectException(new java.io.IOException("test disconnect"));
            }
            if (answer == BrokerAnswer.RETURN) {
                attempt.setReturned(new ReturnedMessage(message, 312, "NO_ROUTE", EVENTS_EXCHANGE,
                        FORECAST_ROUTING_KEY));
            }
            attempt.getFuture().complete(new CorrelationData.Confirm(answer != BrokerAnswer.NACK, null));
            return null;
        }).when(rabbit).send(eq(EVENTS_EXCHANGE), eq(FORECAST_ROUTING_KEY), any(Message.class), any(CorrelationData.class));
    }

    private enum BrokerAnswer {
        ACK, NACK, RETURN, DISCONNECT
    }
}
