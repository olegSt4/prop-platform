package org.prop.policy.config;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
class ExternalHttpConfiguration {

    @Bean
    RestClient infrastructureClient(RestClient.Builder builder,
            @Value("${prop.infrastructure.base-url}") String baseUrl,
            @Value("${prop.infrastructure.connect-timeout}") Duration connectTimeout,
            @Value("${prop.infrastructure.read-timeout}") Duration readTimeout) {
        HttpClient client = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(readTimeout);
        return builder.baseUrl(baseUrl).requestFactory(factory).build();
    }
}
