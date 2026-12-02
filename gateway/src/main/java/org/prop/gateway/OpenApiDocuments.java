package org.prop.gateway;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

@RestController
class OpenApiDocuments {

    private final Map<String, RestClient> services;

    OpenApiDocuments(RestClient.Builder builder, Environment environment) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(5));
        services = List.of("infrastructure", "telemetry", "forecasting", "policy", "planning", "execution")
                .stream().collect(java.util.stream.Collectors.toUnmodifiableMap(name -> name,
                        name -> builder.clone().baseUrl(environment.getRequiredProperty("prop.gateway.upstreams." + name))
                                .requestFactory(factory).build()));
    }

    @GetMapping("/v3/api-docs/{service:infrastructure|telemetry|forecasting|policy|planning|execution}")
    JsonNode document(@PathVariable String service) {
        try {
            if (services.get(service).get().uri("/v3/api-docs").retrieve().body(JsonNode.class)
                    instanceof ObjectNode document) {
                // A relative server URL keeps Swagger's requests on the Gateway origin.
                document.putArray("servers").addObject().put("url", "/");
                return document;
            }
        } catch (RestClientException error) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Service OpenAPI document unavailable.", error);
        }
        throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Invalid service OpenAPI document.");
    }
}
