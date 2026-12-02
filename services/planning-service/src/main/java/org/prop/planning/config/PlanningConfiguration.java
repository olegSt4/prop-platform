package org.prop.planning.config;

import java.time.Clock;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
class PlanningConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    RestClient infrastructureClient(RestClient.Builder builder,
                                    @Value("${prop.infrastructure.base-url}") String baseUrl) {
        return client(builder, baseUrl);
    }

    @Bean
    RestClient policyClient(RestClient.Builder builder, @Value("${prop.policy.base-url}") String baseUrl) {
        return client(builder, baseUrl);
    }

    private static RestClient client(RestClient.Builder builder, String url) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(5));
        return builder.baseUrl(url).requestFactory(factory).build();
    }
}
