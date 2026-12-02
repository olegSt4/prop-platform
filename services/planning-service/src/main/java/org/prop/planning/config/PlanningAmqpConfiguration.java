package org.prop.planning.config;

import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class PlanningAmqpConfiguration {

    public static final String EVENTS = "prop.events";
    public static final String DLX = "prop.dlx";
    public static final String FORECASTS = "planning.forecasts";
    public static final String OUTCOMES = "planning.execution";
    public static final String PLAN_CREATED = "plan.created";

    @Bean
    Declarables planningTopology() {
        TopicExchange events = new TopicExchange(EVENTS);
        DirectExchange dlx = new DirectExchange(DLX);
        Queue forecasts = mainQueue(FORECASTS);
        Queue outcomes = mainQueue(OUTCOMES);
        Queue deadForecasts = QueueBuilder.durable(FORECASTS + ".dlq").build();
        Queue deadOutcomes = QueueBuilder.durable(OUTCOMES + ".dlq").build();
        return new Declarables(events, dlx, forecasts, outcomes, deadForecasts, deadOutcomes,
                BindingBuilder.bind(forecasts).to(events).with("forecast.created"),
                BindingBuilder.bind(outcomes).to(events).with("execution.*"),
                BindingBuilder.bind(deadForecasts).to(dlx).with(FORECASTS),
                BindingBuilder.bind(deadOutcomes).to(dlx).with(OUTCOMES));
    }

    private static Queue mainQueue(String name) {
        return QueueBuilder.durable(name).deadLetterExchange(DLX).deadLetterRoutingKey(name).build();
    }
}
