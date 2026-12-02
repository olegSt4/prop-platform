package org.prop.planning.integration.messaging;

import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import com.fasterxml.jackson.databind.module.SimpleModule;
import jakarta.validation.Validator;
import org.prop.planning.application.InvalidEvent;
import org.prop.planning.domain.PlanningTypes.Forecast;
import org.springframework.amqp.core.Message;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

import static org.prop.planning.integration.messaging.PlanningEvents.*;

@Component
public class EventCodec {

    private final ObjectMapper wire;
    private final Validator validator;

    public EventCodec(ObjectMapper mapper, Validator validator) {
        this.wire = mapper.copy()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                        DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .registerModule(new SimpleModule().addDeserializer(Instant.class, new WireInstant()));
        this.validator = validator;
    }

    public Envelope<Forecast> forecast(Message message) {
        Envelope<JsonNode> envelope = parse(message);
        require(envelope, "ForecastCreated", "forecast.created", message);
        Forecast forecast = payload(envelope, Forecast.class);
        if (!envelope.correlationId().equals(forecast.correlationId())
                || !forecast.topology().contains(forecast.workload()) || !forecast.topology().identitiesAreConsistent()) {
            throw new InvalidEvent("Forecast identity is inconsistent.");
        }
        var predicted = forecast.predicted();
        if (!Double.isFinite(predicted.rps()) || !Double.isFinite(predicted.cpuPercent())
                || !Double.isFinite(predicted.networkBytesPerSecond())) {
            throw new InvalidEvent("Forecast predictions must be finite numbers.");
        }
        return envelope.withPayload(forecast);
    }

    public Envelope<ExecutionEvent> execution(Message message) {
        Envelope<JsonNode> envelope = parse(message);
        return switch (envelope.eventType()) {
            case "ExecutionStarted" -> {
                require(envelope, "ExecutionStarted", "execution.started", message);
                yield envelope.withPayload(payload(envelope, Started.class));
            }
            case "ExecutionCompleted", "ExecutionFailed" -> {
                boolean completed = envelope.eventType().equals("ExecutionCompleted");
                require(envelope, envelope.eventType(), completed ? "execution.completed" : "execution.failed", message);
                Terminal outcome = payload(envelope, Terminal.class);
                if (completed ? !validCompletion(outcome) : outcome.reason() == null) {
                    throw new InvalidEvent("Invalid terminal execution outcome.");
                }
                yield envelope.withPayload(outcome);
            }
            default -> throw new InvalidEvent("Unknown execution event type.");
        };
    }

    private Envelope<JsonNode> parse(Message message) {
        try {
            if (!MediaType.APPLICATION_JSON.isCompatibleWith(
                    MediaType.parseMediaType(message.getMessageProperties().getContentType()))) {
                throw new InvalidEvent("The event must have a JSON content type.");
            }
            Envelope<JsonNode> envelope = wire.readValue(message.getBody(), new TypeReference<>() {});
            if (envelope == null || envelope.schemaVersion() != 1 || envelope.eventId() == null
                    || envelope.correlationId() == null || envelope.occurredAt() == null || envelope.eventType() == null
                    || envelope.payload() == null || !envelope.payload().isObject()) {
                throw new InvalidEvent("Invalid event envelope.");
            }
            return envelope;
        } catch (IOException | IllegalArgumentException error) {
            throw new InvalidEvent("Malformed JSON event.");
        }
    }

    private <T> T payload(Envelope<JsonNode> envelope, Class<T> type) {
        try {
            T body = wire.treeToValue(envelope.payload(), type);
            if (!validator.validate(body).isEmpty()) {
                throw new InvalidEvent("Required event payload values are missing or invalid.");
            }
            return body;
        } catch (IOException | IllegalArgumentException error) {
            throw new InvalidEvent("Malformed event payload.");
        }
    }

    private static void require(Envelope<?> envelope, String type, String key, Message message) {
        if (!type.equals(envelope.eventType()) || !key.equals(message.getMessageProperties().getReceivedRoutingKey())) {
            throw new InvalidEvent("Event type and routing key do not match.");
        }
    }

    private static boolean validCompletion(Terminal outcome) {
        return outcome.reason() == null && outcome.observedState() != null
                && outcome.targetReplicas().equals(outcome.observedState().desiredReplicas())
                && outcome.targetReplicas().equals(outcome.observedState().readyReplicas());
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
