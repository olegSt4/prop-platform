package org.prop.planning.integration.messaging;

import org.prop.planning.application.InvalidEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
class DeliveryAttempts {

    private static final Logger log = LoggerFactory.getLogger(DeliveryAttempts.class);
    private static final int MAX_ATTEMPTS = 3;
    private final Backoff backoff;

    @Autowired
    DeliveryAttempts() {
        this(Thread::sleep);
    }

    DeliveryAttempts(Backoff backoff) {
        this.backoff = backoff;
    }

    void process(Runnable attempt) {
        for (int number = 1; number <= MAX_ATTEMPTS; number++) {
            try {
                if (number > 1) {
                    backoff.pause(number == 2 ? 250 : 500);
                }
                attempt.run();
                return;
            } catch (InvalidEvent error) {
                log.warn("Dead-lettering invalid planning event: {}", error.getMessage());
                throw new AmqpRejectAndDontRequeueException(error.getMessage(), error);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new AmqpRejectAndDontRequeueException("Planning delivery was interrupted.", error);
            } catch (RuntimeException error) {
                if (number == MAX_ATTEMPTS) {
                    throw new AmqpRejectAndDontRequeueException("Planning delivery exhausted its three attempts.", error);
                }
            }
        }
    }

    @FunctionalInterface
    interface Backoff {
        void pause(long milliseconds) throws InterruptedException;
    }
}
