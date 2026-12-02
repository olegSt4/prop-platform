package org.prop.execution.application;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.exception.ConstraintViolationException;
import org.prop.execution.domain.ResourcePlan;
import org.prop.execution.domain.Revalidation;
import org.prop.execution.integration.http.ExecutionInputs;
import org.prop.execution.integration.http.ExecutionInputs.DependencyFailure;
import org.prop.execution.integration.http.ExecutionInputs.RejectedInput;
import org.prop.execution.integration.http.KubernetesAdapter;
import org.prop.execution.integration.http.KubernetesAdapter.MutationFailure;
import org.prop.execution.integration.messaging.ConfirmedOutcomePublisher;
import org.prop.execution.integration.messaging.ExecutionEvents.Envelope;
import org.prop.execution.persistence.OperationStore;
import org.prop.execution.persistence.OperationStore.Work;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import static org.prop.execution.domain.ExecutionTypes.*;

@Service
public class ExecutionWorkflow {

    private final OperationStore store;
    private final ExecutionInputs inputs;
    private final KubernetesAdapter kubernetes;
    private final ConfirmedOutcomePublisher publisher;
    private final ReadinessCheck readiness;
    private final Clock clock;

    ExecutionWorkflow(OperationStore store, ExecutionInputs inputs, KubernetesAdapter kubernetes,
                      ConfirmedOutcomePublisher publisher, ReadinessCheck readiness, Clock clock) {
        this.store = store;
        this.inputs = inputs;
        this.kubernetes = kubernetes;
        this.publisher = publisher;
        this.readiness = readiness;
        this.clock = clock;
    }

    public void process(Envelope<ResourcePlan> event, UUID owner, boolean lastAttempt) {
        Work work = store.existing(event, owner).orElseGet(() -> reserve(event, owner));
        ResourcePlan plan = event.payload();
        UUID id = work.operationId();
        switch (work.progress()) {
            case TERMINAL -> { }
            case RESERVED -> execute(plan, id, owner, lastAttempt);
            case START_ATTEMPTED -> store.finish(plan, id, owner, Reason.START_PUBLICATION_FAILED, null);
            case MUTATION_INTENT -> store.finish(plan, id, owner, Reason.SCALING_RESULT_UNKNOWN, null);
            case ACTIVE_DUPLICATE -> { return; }
        }
        store.terminalToSend(id).ifPresent(outcome -> {
            if (!publisher.send(outcome)) {
                throw new IllegalStateException("Terminal execution publication still requires confirmation.");
            }
            store.confirmTerminal(id);
        });
    }

    private Work reserve(Envelope<ResourcePlan> event, UUID owner) {
        try {
            return store.create(event, owner, null);
        } catch (DataIntegrityViolationException error) {
            String constraint = reservationConstraint(error);
            if (!"uq_execution_active_workload".equals(constraint) && !"uq_execution_plan".equals(constraint)) {
                throw error;
            }
            // The failed insertion transaction has rolled back. Another owner may have created this same plan.
            return store.existing(event, owner).orElseGet(() -> {
                if ("uq_execution_plan".equals(constraint)) {
                    throw error;
                }
                return store.create(event, owner, Reason.CONFLICT);
            });
        }
    }

    private static String reservationConstraint(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation) {
                return violation.getConstraintName();
            }
        }
        return null;
    }

    private void execute(ResourcePlan plan, UUID id, UUID owner, boolean lastAttempt) {
        if (plan.expired(clock.instant())) {
            store.finish(plan, id, owner, Reason.PLAN_EXPIRED, null);
            return;
        }
        ReplicaState actual;
        try {
            Reason invalid = Revalidation.workload(plan, inputs.workload(plan.workload().workloadId()));
            if (invalid != null) {
                store.finish(plan, id, owner, invalid, null);
                return;
            }
            Policy policy = inputs.policy(plan.workload().workloadId());
            invalid = Revalidation.policy(plan, policy);
            if (invalid != null) {
                store.finish(plan, id, owner, invalid, null);
                return;
            }
            actual = kubernetes.read(plan.workload());
            Instant lastSuccess = store.latestSuccess(plan.workload().workloadId());
            invalid = Revalidation.state(plan, actual, policy, lastSuccess, clock.instant());
            if (invalid != null) {
                store.finish(plan, id, owner, invalid, actual);
                return;
            }
        } catch (RejectedInput rejected) {
            store.finish(plan, id, owner, rejected.reason(), null);
            return;
        } catch (DependencyFailure transientFailure) {
            if (plan.expired(clock.instant())) {
                store.finish(plan, id, owner, Reason.PLAN_EXPIRED, null);
                return;
            }
            if (!lastAttempt) {
                throw transientFailure;
            }
            store.finish(plan, id, owner, Reason.DEPENDENCY_UNAVAILABLE, null);
            return;
        }
        startAndScale(plan, id, owner, actual);
    }

    private void startAndScale(ResourcePlan plan, UUID id, UUID owner, ReplicaState actual) {
        var start = store.beginStart(plan, id, owner, actual);
        if (start.isEmpty()) {
            return;
        }
        if (!publisher.send(start.get())) {
            store.finish(plan, id, owner, Reason.START_PUBLICATION_FAILED, null);
            return;
        }
        if (!store.beginMutation(plan, id, owner)) {
            return;
        }
        Instant mutationStarted = clock.instant();
        try {
            ReplicaState applied = kubernetes.setTarget(plan.workload(), plan.targetReplicas(), plan.expiresAt());
            store.observe(id, owner, applied);
        } catch (MutationFailure failure) {
            store.finish(plan, id, owner, failure.reason(), null);
            return;
        }
        Reason failure = readiness.await(plan, mutationStarted, state -> store.observe(id, owner, state));
        store.finish(plan, id, owner, failure, null);
    }
}
