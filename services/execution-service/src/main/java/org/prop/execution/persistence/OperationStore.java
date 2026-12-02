package org.prop.execution.persistence;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.prop.execution.application.InvalidEvent;
import org.prop.execution.domain.ResourcePlan;
import org.prop.execution.integration.messaging.ExecutionEvents.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import static org.prop.execution.domain.ExecutionTypes.*;
import static org.prop.execution.persistence.ScalingOperation.Publication;
import static org.prop.execution.persistence.ScalingOperation.Stage;

@Repository
public class OperationStore {

    private final OperationRepository operations;
    private final EntityManager entities;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final Clock clock;

    public OperationStore(OperationRepository operations, EntityManager entities, JdbcTemplate jdbc, ObjectMapper json,
                          Clock clock) {
        this.operations = operations;
        this.entities = entities;
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Optional<Operation> get(UUID id) {
        return operations.findById(id).map(this::view);
    }

    @Transactional(readOnly = true)
    public List<Operation> search(UUID planId, UUID workloadId) {
        return operations.search(planId, workloadId).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public Instant latestSuccess(UUID workloadId) {
        return operations.findFirstByWorkloadIdAndStatusOrderByCompletedAtDesc(workloadId, Status.COMPLETED)
                .map(row -> row.completedAt).orElse(null);
    }

    @Transactional
    public Optional<Work> existing(Envelope<ResourcePlan> event, UUID owner) {
        return find(event, owner);
    }

    @Transactional
    public Work create(Envelope<ResourcePlan> event, UUID owner, Reason rejection) {
        var existing = find(event, owner);
        if (existing.isPresent()) {
            return existing.get();
        }
        ResourcePlan plan = event.payload();
        Instant now = clock.instant();
        if (plan.expired(now)) {
            rejection = Reason.PLAN_EXPIRED;
        }
        ScalingOperation row = new ScalingOperation(plan, encode(plan), owner, now);
        if (rejection != null) {
            terminate(row, plan, rejection, null, now);
        }
        entities.persist(row);
        entities.flush();
        recordIdentities(event);
        return work(row, owner);
    }

    @Transactional
    public Optional<Outgoing> beginStart(ResourcePlan plan, UUID id, UUID owner, ReplicaState actual) {
        ScalingOperation row = owned(id, owner, Stage.RESERVED);
        Instant now = clock.instant();
        if (plan.expired(now)) {
            terminate(row, plan, Reason.PLAN_EXPIRED, actual, now);
            return Optional.empty();
        }
        row.observe(actual);
        row.stage = Stage.START_ATTEMPTED;
        row.startEvent = encode(new Envelope<>(UUID.randomUUID(), plan.correlationId(), 1, "ExecutionStarted", now,
                new Started(id, plan.planId(), plan.workload(), now)));
        return Optional.of(new Outgoing("execution.started", row.startEvent));
    }

    @Transactional
    public boolean beginMutation(ResourcePlan plan, UUID id, UUID owner) {
        ScalingOperation row = owned(id, owner, Stage.START_ATTEMPTED);
        Instant now = clock.instant();
        if (plan.expired(now)) {
            terminate(row, plan, Reason.PLAN_EXPIRED, null, now);
            return false;
        }
        row.stage = Stage.MUTATION_INTENT;
        return true;
    }

    @Transactional
    public void observe(UUID id, UUID owner, ReplicaState state) {
        owned(id, owner, Stage.MUTATION_INTENT).observe(state);
    }

    @Transactional
    public void finish(ResourcePlan plan, UUID id, UUID owner, Reason reason, ReplicaState observed) {
        ScalingOperation row = lock(id);
        if (row.status != Status.ACTIVE || !row.owner.equals(owner)) {
            throw new IllegalStateException("Only the active operation owner may finish execution.");
        }
        terminate(row, plan, reason, observed, clock.instant());
    }

    @Transactional
    public Optional<Outgoing> terminalToSend(UUID id) {
        ScalingOperation row = lock(id);
        if (row.status == Status.ACTIVE || row.publication == Publication.CONFIRMED) {
            return Optional.empty();
        }
        row.publication = Publication.UNCERTAIN;
        return Optional.of(new Outgoing(row.status == Status.COMPLETED ? "execution.completed" : "execution.failed",
                row.terminalEvent));
    }

    @Transactional
    public void confirmTerminal(UUID id) {
        ScalingOperation row = lock(id);
        if (row.status == Status.ACTIVE) {
            throw new IllegalStateException("An active operation has no terminal event.");
        }
        row.publication = Publication.CONFIRMED;
    }

    private Optional<Work> find(Envelope<ResourcePlan> event, UUID owner) {
        return operations.findByPlanId(event.payload().planId()).map(row -> {
            if (!row.planSnapshot.equals(encode(event.payload()))) {
                throw new InvalidEvent("Plan ID already identifies a different payload.");
            }
            recordIdentities(event);
            return work(row, owner);
        });
    }

    private void recordIdentities(Envelope<ResourcePlan> event) {
        ResourcePlan plan = event.payload();
        String forecast = encode(plan.forecast());
        String envelope = encode(event);
        jdbc.update("""
                insert into execution_forecast_snapshot (forecast_id, snapshot) values (?, ?)
                on conflict (forecast_id) do nothing
                """, plan.forecast().forecastId(), forecast);
        if (!forecast.equals(jdbc.queryForObject(
                "select snapshot from execution_forecast_snapshot where forecast_id = ?", String.class,
                plan.forecast().forecastId()))) {
            throw new InvalidEvent("Forecast ID already identifies a different forecast.");
        }
        jdbc.update("""
                insert into execution_event_receipt (event_id, plan_id, envelope) values (?, ?, ?)
                on conflict (event_id) do nothing
                """, event.eventId(), plan.planId(), envelope);
        if (!envelope.equals(jdbc.queryForObject(
                "select envelope from execution_event_receipt where event_id = ?", String.class, event.eventId()))) {
            throw new InvalidEvent("Event ID already identifies a different envelope.");
        }
    }

    private ScalingOperation lock(UUID id) {
        return operations.lockById(id).orElseThrow();
    }

    private ScalingOperation owned(UUID id, UUID owner, Stage expected) {
        ScalingOperation row = lock(id);
        if (row.status != Status.ACTIVE || !row.owner.equals(owner) || row.stage != expected) {
            throw new IllegalStateException("Execution progress or ownership has changed.");
        }
        return row;
    }

    private void terminate(ScalingOperation row, ResourcePlan plan, Reason reason, ReplicaState observed, Instant now) {
        row.observe(observed);
        if (reason == null && (row.observed() == null || !row.observed().atTarget(row.targetReplicas))) {
            throw new IllegalStateException("Execution completion requires both replica counts at target.");
        }
        row.status = reason == null ? Status.COMPLETED : Status.FAILED;
        row.reason = reason;
        row.completedAt = now;
        String type = reason == null ? "ExecutionCompleted" : "ExecutionFailed";
        row.terminalEvent = encode(new Envelope<>(UUID.randomUUID(), plan.correlationId(), 1, type, now,
                new Terminal(row.operationId, plan.planId(), plan.workload(), plan.targetReplicas(), row.observed(), now,
                        reason)));
    }

    private Work work(ScalingOperation row, UUID owner) {
        Progress progress;
        if (row.status != Status.ACTIVE) {
            progress = Progress.TERMINAL;
        } else if (!row.owner.equals(owner)) {
            progress = Progress.ACTIVE_DUPLICATE;
        } else {
            progress = switch (row.stage) {
                case RESERVED -> Progress.RESERVED;
                case START_ATTEMPTED -> Progress.START_ATTEMPTED;
                case MUTATION_INTENT -> Progress.MUTATION_INTENT;
            };
        }
        return new Work(row.operationId, progress);
    }

    private Operation view(ScalingOperation row) {
        try {
            return row.toOperation(json.readValue(row.planSnapshot, ResourcePlan.class));
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Stored resource plan is invalid.", error);
        }
    }

    private String encode(Object object) {
        try {
            return json.writeValueAsString(object);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Could not encode execution record.", error);
        }
    }

    public record Work(UUID operationId, Progress progress) {
    }

    public enum Progress { RESERVED, ACTIVE_DUPLICATE, START_ATTEMPTED, MUTATION_INTENT, TERMINAL }
}
