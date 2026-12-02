package org.prop.execution.config;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.time.Clock;
import java.time.Duration;

import org.prop.execution.application.ReadinessCheck.Sleeper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
class ExecutionConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    Sleeper readinessSleeper() {
        return Thread::sleep;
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

    @Bean
    RestClient kubernetesClient(RestClient.Builder builder, @Value("${prop.kubernetes.base-url}") String baseUrl) {
        return client(builder, baseUrl);
    }

    private static RestClient client(RestClient.Builder builder, String url) {
        var factory = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(HttpURLConnection connection, String method) throws IOException {
                super.prepareConnection(connection, method);
                connection.setInstanceFollowRedirects(false);
            }
        };
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(5));
        return builder.baseUrl(url).requestFactory(factory).build();
    }
}
