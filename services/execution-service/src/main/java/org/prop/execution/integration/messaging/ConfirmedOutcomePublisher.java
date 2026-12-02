package org.prop.execution.integration.messaging;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import org.prop.execution.integration.messaging.ExecutionEvents.Outgoing;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import static org.prop.execution.config.ExecutionAmqpConfiguration.EVENTS;

@Component
public class ConfirmedOutcomePublisher {

    private final RabbitTemplate rabbit;
    private final Supplier<CorrelationData> correlations;

    @Autowired
    public ConfirmedOutcomePublisher(RabbitTemplate rabbit) {
        this(rabbit, CorrelationData::new);
    }

    ConfirmedOutcomePublisher(RabbitTemplate rabbit, Supplier<CorrelationData> correlations) {
        this.rabbit = rabbit;
        this.correlations = correlations;
    }

    public boolean send(Outgoing event) {
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        var attempt = correlations.get();
        try {
            rabbit.send(EVENTS, event.routingKey(),
                    new Message(event.json().getBytes(StandardCharsets.UTF_8), properties), attempt);
            var confirm = attempt.getFuture().get(3, TimeUnit.SECONDS);
            return confirm.isAck() && attempt.getReturned() == null;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return false;
        } catch (AmqpException | ExecutionException | TimeoutException error) {
            return false;
        }
    }
}
