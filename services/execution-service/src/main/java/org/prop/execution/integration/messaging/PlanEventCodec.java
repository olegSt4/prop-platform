package org.prop.execution.integration.messaging;

import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import com.fasterxml.jackson.databind.module.SimpleModule;
import jakarta.validation.Validator;
import org.prop.execution.application.InvalidEvent;
import org.prop.execution.domain.ResourcePlan;
import org.springframework.amqp.core.Message;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

import static org.prop.execution.config.ExecutionAmqpConfiguration.PLAN_CREATED;
import static org.prop.execution.integration.messaging.ExecutionEvents.Envelope;

@Component
class PlanEventCodec {

    private final ObjectMapper wire;
    private final Validator validator;

    PlanEventCodec(ObjectMapper json, Validator validator) {
        this.wire = json.copy()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                        DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .registerModule(new SimpleModule().addDeserializer(Instant.class, new WireInstant()));
        this.validator = validator;
    }

    Envelope<ResourcePlan> decode(Message message) {
        try {
            Envelope<ResourcePlan> event = wire.readValue(message.getBody(), new TypeReference<>() {});
            if (!MediaType.APPLICATION_JSON.isCompatibleWith(
                    MediaType.parseMediaType(message.getMessageProperties().getContentType()))
                    || !PLAN_CREATED.equals(message.getMessageProperties().getReceivedRoutingKey())
                    || event == null || event.schemaVersion() != 1 || !"ResourcePlanCreated".equals(event.eventType())
                    || event.eventId() == null || event.correlationId() == null || event.occurredAt() == null
                    || event.payload() == null || !validator.validate(event.payload()).isEmpty()) {
                throw new InvalidEvent("Invalid resource plan envelope or payload.");
            }
            ResourcePlan plan = event.payload();
            if (!event.correlationId().equals(plan.correlationId())
                    || !plan.correlationId().equals(plan.forecast().correlationId())
                    || !plan.policy().workloadId().equals(plan.workload().workloadId())
                    || !plan.forecast().topology().matches(plan.workload()) || !plan.forecast().predicted().finite()) {
                throw new InvalidEvent("Resource plan identity or forecast conflicts with its envelope.");
            }
            return event;
        } catch (IOException | IllegalArgumentException error) {
            throw new InvalidEvent("Malformed resource plan JSON.");
        }
    }

    private static final class WireInstant extends StdDeserializer<Instant> {
        WireInstant() {
            super(Instant.class);
        }

        @Override
        public Instant deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return context.reportInputMismatch(Instant.class, "Expected an ISO-8601 instant string.");
            }
            try {
                return Instant.parse(parser.getText());
            } catch (DateTimeParseException error) {
                return context.reportInputMismatch(Instant.class, "Invalid ISO-8601 instant.");
            }
        }
    }
}
