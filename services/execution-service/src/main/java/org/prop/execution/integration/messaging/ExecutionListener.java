package org.prop.execution.integration.messaging;

import java.util.UUID;

import org.prop.execution.application.ExecutionWorkflow;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import static org.prop.execution.config.ExecutionAmqpConfiguration.PLANS;

@Component
class ExecutionListener {

    private final PlanEventCodec codec;
    private final ExecutionWorkflow workflow;
    private final DeliveryAttempts attempts;

    ExecutionListener(PlanEventCodec codec, ExecutionWorkflow workflow, DeliveryAttempts attempts) {
        this.codec = codec;
        this.workflow = workflow;
        this.attempts = attempts;
    }

    @RabbitListener(id = "execution-plans", queues = PLANS)
    void plan(Message message) {
        UUID owner = UUID.randomUUID();
        attempts.process(lastAttempt -> workflow.process(codec.decode(message), owner, lastAttempt));
    }
}
