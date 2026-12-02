package org.prop.planning.persistence;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.prop.planning.application.InvalidEvent;
import org.prop.planning.domain.Plan;
import org.prop.planning.domain.PlanLifecycle;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import static org.prop.planning.domain.PlanningTypes.*;
import static org.prop.planning.integration.messaging.PlanningEvents.*;

@Repository
public class PlanStore {

    private final PlanRepository plans;
    private final EntityManager entities;
    private final ObjectMapper json;
    private final Clock clock;

    public PlanStore(PlanRepository plans, EntityManager entities, ObjectMapper json, Clock clock) {
        this.plans = plans;
        this.entities = entities;
        this.json = json;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Optional<Plan> get(UUID id) {
        return plans.findById(id).map(row -> row.toPlan(snapshot(row)));
    }

    @Transactional(readOnly = true)
    public List<Plan> search(UUID correlationId, UUID workloadId) {
        return plans.search(correlationId, workloadId).stream().map(row -> row.toPlan(snapshot(row))).toList();
    }

    @Transactional(readOnly = true)
    public Instant latestSuccess(UUID workloadId) {
        return plans.latestSuccess(workloadId);
    }

    @Transactional
    public Optional<UUID> existingForecast(Envelope<Forecast> event) {
        return findForecast(event).map(row -> row.planId);
    }

    @Transactional
    public UUID saveDecision(Envelope<Forecast> event, Plan decision) {
        Optional<PlanEntity> existing = findForecast(event);
        if (existing.isPresent()) {
            return existing.get().planId;
        }
        String publication = decision.status() == Status.PLANNED ? encode(ResourcePlanCreated.event(decision)) : null;
        entities.persist(new PlanEntity(decision, encode(new PlanEntity.Snapshot(decision)), publication));
        entities.flush();
        remember(event, decision.planId());
        return decision.planId();
    }

    @Transactional
    public Optional<SendIntent> beginPublication(UUID planId) {
        PlanEntity row = locked(planId);
        if (row.publicationEvent == null || row.status == Status.EXPIRED
                || row.publicationState == PublicationState.CONFIRMED) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        if (PlanLifecycle.expiresBeforeSend(row.status, row.publicationState, row.expiresAt, now)) {
            expire(row, now);
            return Optional.empty();
        }
        PublicationState before = row.publicationState;
        row.publicationState = PublicationState.UNCERTAIN;
        return Optional.of(new SendIntent(row.publicationEvent, before, row.expiresAt));
    }

    @Transactional
    public PublicationDisposition finishPublication(UUID planId, PublicationState before, PublishResult result) {
        PlanEntity row = locked(planId);
        if (result == PublishResult.CONFIRMED || row.publicationState == PublicationState.CONFIRMED) {
            row.publicationState = PublicationState.CONFIRMED;
            return PublicationDisposition.COMPLETE;
        }
        if (result == PublishResult.NOT_DELIVERED) {
            row.publicationState = PlanLifecycle.afterDefiniteNonDelivery(before, row.status);
            Instant now = clock.instant();
            if (PlanLifecycle.expiresBeforeSend(row.status, row.publicationState, row.expiresAt, now)) {
                expire(row, now);
                return PublicationDisposition.COMPLETE;
            }
        }
        return PublicationDisposition.RETRY;
    }

    @Transactional
    public void recordExecution(Envelope<ExecutionEvent> event) {
        ExecutionEvent outcome = event.payload();
        PlanEntity row = locked(outcome.planId());
        PlanEntity.Snapshot snapshot = snapshot(row);
        require(!conflicts(event) && row.correlationId.equals(event.correlationId())
                && snapshot.forecast().workload().equals(outcome.workload())
                && (row.operationId == null || row.operationId.equals(outcome.operationId()))
                && PlanLifecycle.acceptsExecution(row.status, row.publicationState),
                "Execution identity or plan state conflicts with the stored plan.");

        String payload = encode(outcome);
        if (outcome instanceof Started) {
            require(row.startedOutcome == null || row.startedOutcome.equals(payload),
                    "Conflicting execution start.");
            row.startedOutcome = payload;
            if (row.status == Status.PLANNED) {
                row.status = Status.EXECUTING;
            }
        } else if (outcome instanceof Terminal terminal) {
            Status status = "ExecutionCompleted".equals(event.eventType()) ? Status.COMPLETED : Status.FAILED;
            require(terminal.targetReplicas().equals(snapshot.targetReplicas()),
                    "Execution target does not match the plan.");
            if (PlanLifecycle.terminal(row.status)) {
                require(row.status == status && Objects.equals(row.terminalOutcome, payload),
                        "Conflicting terminal outcome.");
            } else {
                row.status = status;
                row.reason = terminal.reason();
                row.completedAt = terminal.completedAt();
                row.terminalOutcome = payload;
            }
        }
        row.operationId = outcome.operationId();
        remember(event, row.planId);
    }

    private Optional<PlanEntity> findForecast(Envelope<Forecast> event) {
        require(!conflicts(event), "Event ID already identifies different content.");
        Optional<PlanEntity> found = plans.findByForecastId(event.payload().forecastId());
        found.ifPresent(row -> {
            require(snapshot(row).forecast().equals(event.payload()), "Forecast ID already identifies different content.");
            remember(event, row.planId);
        });
        return found;
    }

    private PlanEntity locked(UUID id) {
        return plans.lockById(id).orElseThrow(() -> new InvalidEvent("Unknown plan ID."));
    }

    private boolean conflicts(Envelope<?> event) {
        EventReceipt receipt = entities.find(EventReceipt.class, event.eventId());
        return receipt != null && !receipt.envelope.equals(encode(event));
    }

    private void remember(Envelope<?> event, UUID planId) {
        EventReceipt receipt = entities.find(EventReceipt.class, event.eventId());
        String encoded = encode(event);
        if (receipt == null) {
            entities.persist(new EventReceipt(event.eventId(), planId, encoded));
        } else {
            require(receipt.planId.equals(planId) && receipt.envelope.equals(encoded),
                    "Event ID already identifies different content.");
        }
    }

    private PlanEntity.Snapshot snapshot(PlanEntity row) {
        try {
            return json.readValue(row.snapshot, PlanEntity.Snapshot.class);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Stored plan snapshot is invalid.", error);
        }
    }

    private String encode(Object object) {
        try {
            return json.writeValueAsString(object);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Could not encode planning record.", error);
        }
    }

    private static void expire(PlanEntity row, Instant now) {
        row.status = Status.EXPIRED;
        row.reason = Reason.PLAN_EXPIRED;
        row.completedAt = now;
    }

    private static void require(boolean valid, String detail) {
        if (!valid) {
            throw new InvalidEvent(detail);
        }
    }

    public record SendIntent(String json, PublicationState before, Instant expiresAt) {
    }

    public enum PublishResult { CONFIRMED, NOT_DELIVERED, UNCERTAIN }

    public enum PublicationDisposition { COMPLETE, RETRY }
}
