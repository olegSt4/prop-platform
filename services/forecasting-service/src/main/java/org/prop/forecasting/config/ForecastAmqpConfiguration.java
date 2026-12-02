package org.prop.forecasting.config;

import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class ForecastAmqpConfiguration {

    public static final String EVENTS_EXCHANGE = "prop.events";
    public static final String FORECAST_ROUTING_KEY = "forecast.created";
    private static final String DEAD_LETTER_EXCHANGE = "prop.dlx";
    private static final String FORECAST_QUEUE = "planning.forecasts";

    @Bean
    Declarables forecastTopology() {
        TopicExchange events = new TopicExchange(EVENTS_EXCHANGE);
        DirectExchange deadLetters = new DirectExchange(DEAD_LETTER_EXCHANGE);
        Queue forecasts = QueueBuilder.durable(FORECAST_QUEUE)
                .deadLetterExchange(DEAD_LETTER_EXCHANGE).deadLetterRoutingKey(FORECAST_QUEUE).build();
        Queue deadForecasts = QueueBuilder.durable(FORECAST_QUEUE + ".dlq").build();
        return new Declarables(events, deadLetters, forecasts, deadForecasts,
                BindingBuilder.bind(forecasts).to(events).with(FORECAST_ROUTING_KEY),
                BindingBuilder.bind(deadForecasts).to(deadLetters).with(FORECAST_QUEUE));
    }
}
