package org.prop.planning.integration.messaging;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import org.prop.planning.persistence.PlanStore.PublishResult;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import static org.prop.planning.config.PlanningAmqpConfiguration.*;
import static org.prop.planning.persistence.PlanStore.PublishResult.*;

@Component
public class ConfirmedPlanPublisher {

    private final RabbitTemplate rabbit;
    private final Supplier<CorrelationData> correlations;

    @Autowired
    public ConfirmedPlanPublisher(RabbitTemplate rabbit) {
        this(rabbit, CorrelationData::new);
    }

    ConfirmedPlanPublisher(RabbitTemplate rabbit, Supplier<CorrelationData> correlations) {
        this.rabbit = rabbit;
        this.correlations = correlations;
    }

    public PublishResult send(String storedEvent) {
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        // The broker token identifies this send. The persisted envelope identifies the business event.
        CorrelationData attempt = correlations.get();
        try {
            rabbit.send(EVENTS, PLAN_CREATED, new Message(storedEvent.getBytes(StandardCharsets.UTF_8), properties), attempt);
            var confirmation = attempt.getFuture().get(3, TimeUnit.SECONDS);
            if (attempt.getReturned() != null) {
                return NOT_DELIVERED;
            }
            if (confirmation.isAck()) {
                return CONFIRMED;
            }
            return confirmation.getReason() == null ? NOT_DELIVERED : UNCERTAIN;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return UNCERTAIN;
        } catch (AmqpException | ExecutionException | TimeoutException error) {
            return attempt.getReturned() == null ? UNCERTAIN : NOT_DELIVERED;
        }
    }
}
