package org.prop.execution.integration.messaging;

import org.prop.execution.application.InvalidEvent;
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

    void process(Attempt attempt) {
        for (int number = 1; number <= MAX_ATTEMPTS; number++) {
            try {
                if (number > 1) {
                    backoff.pause(number == 2 ? 250 : 500);
                }
                attempt.run(number == MAX_ATTEMPTS);
                return;
            } catch (InvalidEvent error) {
                log.warn("Dead-lettering invalid execution event: {}", error.getMessage());
                throw new AmqpRejectAndDontRequeueException(error.getMessage(), error);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new AmqpRejectAndDontRequeueException("Execution delivery was interrupted.", error);
            } catch (RuntimeException error) {
                if (number == MAX_ATTEMPTS) {
                    throw new AmqpRejectAndDontRequeueException("Execution delivery exhausted its three attempts.", error);
                }
            }
        }
    }

    @FunctionalInterface
    interface Attempt {
        void run(boolean lastAttempt);
    }

    @FunctionalInterface
    interface Backoff {
        void pause(long milliseconds) throws InterruptedException;
    }
}
