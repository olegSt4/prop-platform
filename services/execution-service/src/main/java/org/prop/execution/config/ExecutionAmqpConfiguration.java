package org.prop.execution.config;

import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class ExecutionAmqpConfiguration {

    public static final String EVENTS = "prop.events";
    public static final String DLX = "prop.dlx";
    public static final String PLANS = "execution.plans";
    public static final String PLAN_CREATED = "plan.created";

    @Bean
    Declarables executionTopology() {
        var events = new TopicExchange(EVENTS);
        var dlx = new DirectExchange(DLX);
        var plans = QueueBuilder.durable(PLANS).deadLetterExchange(DLX).deadLetterRoutingKey(PLANS).build();
        var deadPlans = QueueBuilder.durable(PLANS + ".dlq").build();
        return new Declarables(events, dlx, plans, deadPlans,
                BindingBuilder.bind(plans).to(events).with(PLAN_CREATED), BindingBuilder.bind(deadPlans).to(dlx).with(PLANS));
    }
}
