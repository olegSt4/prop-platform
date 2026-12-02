package org.prop.forecasting.integration.messaging;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.prop.forecasting.application.ForecastProblem;
import org.prop.forecasting.domain.Forecast;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import static org.prop.forecasting.config.ForecastAmqpConfiguration.EVENTS_EXCHANGE;
import static org.prop.forecasting.config.ForecastAmqpConfiguration.FORECAST_ROUTING_KEY;

@Component
public class ForecastPublisher {

    private static final int MAX_ATTEMPTS = 3;

    private final RabbitTemplate rabbit;
    private final ObjectMapper json;
    private final Backoff backoff;
    private final Supplier<CorrelationData> correlations;

    @Autowired
    public ForecastPublisher(RabbitTemplate rabbit, ObjectMapper json) {
        this(rabbit, json, Thread::sleep, CorrelationData::new);
    }

    ForecastPublisher(RabbitTemplate rabbit, ObjectMapper json, Backoff backoff,
                      Supplier<CorrelationData> correlations) {
        this.rabbit = rabbit;
        this.json = json;
        this.backoff = backoff;
        this.correlations = correlations;
    }

    public void publish(Forecast forecast) {
        UUID eventId = UUID.randomUUID();
        byte[] body;
        try {
            body = json.writeValueAsBytes(new Envelope(eventId, forecast.correlationId(), 1, "ForecastCreated",
                    forecast.generatedAt(), forecast));
        } catch (JsonProcessingException error) {
            throw publicationError(false);
        }

        boolean uncertain = false;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            if (attempt > 1) {
                try {
                    backoff.pause(attempt == 2 ? 250 : 500);
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            try {
                Outcome outcome = send(body, eventId, forecast.correlationId());
                if (outcome == Outcome.ROUTED) {
                    return;
                }
                uncertain |= outcome == Outcome.UNCERTAIN;
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                uncertain = true;
                break;
            }
        }
        throw publicationError(uncertain);
    }

    private Outcome send(byte[] body, UUID eventId, UUID correlationId) throws InterruptedException {
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        properties.setMessageId(eventId.toString());
        properties.setCorrelationId(correlationId.toString());
        // Every send needs a distinct broker correlation token so a late return cannot attach to a later send.
        // The event identity and its JSON stay the same across all attempts.
        CorrelationData attempt = correlations.get();
        try {
            rabbit.send(EVENTS_EXCHANGE, FORECAST_ROUTING_KEY, new Message(body, properties), attempt);
            CorrelationData.Confirm confirm = attempt.getFuture().get(3, TimeUnit.SECONDS);
            // Spring AMQP populates the returned message before completing the confirm future.
            if (attempt.getReturned() != null) {
                return Outcome.NOT_DELIVERED;
            }
            if (confirm.isAck()) {
                return Outcome.ROUTED;
            }
            // A channel/connection shutdown can generate a local nack with a cause.
            return confirm.getReason() == null ? Outcome.NOT_DELIVERED : Outcome.UNCERTAIN;
        } catch (AmqpException | TimeoutException | ExecutionException error) {
            return attempt.getReturned() == null ? Outcome.UNCERTAIN : Outcome.NOT_DELIVERED;
        }
    }

    private static ForecastProblem publicationError(boolean uncertain) {
        return uncertain
                ? new ForecastProblem(HttpStatus.SERVICE_UNAVAILABLE, "PUBLICATION_UNCERTAIN",
                        "Forecast publication could not be confirmed and may have been delivered.")
                : new ForecastProblem(HttpStatus.SERVICE_UNAVAILABLE, "PUBLICATION_FAILED",
                        "Forecast publication did not reach a destination.");
    }

    private enum Outcome {
        ROUTED, NOT_DELIVERED, UNCERTAIN
    }

    @FunctionalInterface
    interface Backoff {
        void pause(long milliseconds) throws InterruptedException;
    }

    private record Envelope(UUID eventId, UUID correlationId, int schemaVersion, String eventType,
                            Instant occurredAt, Forecast payload) {
    }
}
