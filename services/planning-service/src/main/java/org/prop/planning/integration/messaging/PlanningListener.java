package org.prop.planning.integration.messaging;

import org.prop.planning.application.PlanningWorkflow;
import org.prop.planning.persistence.PlanStore;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import static org.prop.planning.config.PlanningAmqpConfiguration.*;

@Component
class PlanningListener {

    private final EventCodec codec;
    private final PlanningWorkflow workflow;
    private final PlanStore store;
    private final DeliveryAttempts attempts;

    PlanningListener(EventCodec codec, PlanningWorkflow workflow, PlanStore store, DeliveryAttempts attempts) {
        this.codec = codec;
        this.workflow = workflow;
        this.store = store;
        this.attempts = attempts;
    }

    @RabbitListener(id = "planning-forecasts", queues = FORECASTS)
    void forecast(Message message) {
        attempts.process(() -> workflow.processForecast(codec.forecast(message)));
    }

    @RabbitListener(id = "planning-outcomes", queues = OUTCOMES)
    void execution(Message message) {
        attempts.process(() -> store.recordExecution(codec.execution(message)));
    }
}
