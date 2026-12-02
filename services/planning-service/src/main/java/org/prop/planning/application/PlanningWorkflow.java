package org.prop.planning.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.prop.planning.domain.DecisionEngine;
import org.prop.planning.domain.Plan;
import org.prop.planning.integration.http.PlanningInputs;
import org.prop.planning.integration.http.PlanningInputs.RejectedInput;
import org.prop.planning.integration.messaging.ConfirmedPlanPublisher;
import org.prop.planning.persistence.PlanStore;
import org.prop.planning.persistence.PlanStore.PublicationDisposition;
import org.prop.planning.persistence.PlanStore.PublishResult;
import org.prop.planning.persistence.PlanStore.SendIntent;
import org.springframework.stereotype.Service;

import static org.prop.planning.domain.PlanningTypes.*;
import static org.prop.planning.integration.messaging.PlanningEvents.*;

@Service
public class PlanningWorkflow {

    private final DecisionEngine decisions;
    private final PlanningInputs inputs;
    private final PlanStore store;
    private final ConfirmedPlanPublisher publisher;
    private final Clock clock;

    public PlanningWorkflow(DecisionEngine decisions, PlanningInputs inputs, PlanStore store,
                            ConfirmedPlanPublisher publisher, Clock clock) {
        this.decisions = decisions;
        this.inputs = inputs;
        this.store = store;
        this.publisher = publisher;
        this.clock = clock;
    }

    public void processForecast(Envelope<Forecast> event) {
        UUID planId = store.existingForecast(event).orElseGet(() -> store.saveDecision(event, decide(event.payload())));
        Optional<SendIntent> intent = store.beginPublication(planId);
        if (intent.isEmpty()) {
            return;
        }
        SendIntent pending = intent.get();
        PublishResult result = pending.before() == PublicationState.NOT_SENT && !clock.instant().isBefore(pending.expiresAt())
                ? PublishResult.NOT_DELIVERED : publisher.send(pending.json());
        if (store.finishPublication(planId, pending.before(), result) == PublicationDisposition.RETRY) {
            throw new IllegalStateException("ResourcePlanCreated publication is still required.");
        }
    }

    private Plan decide(Forecast forecast) {
        Instant now = clock.instant();
        Reason rejection = decisions.forecastRejection(forecast, now);
        if (rejection != null) {
            return decisions.reject(forecast, null, null, rejection, now);
        }

        ReplicaState state = null;
        Policy policy;
        try {
            Workload workload = inputs.workload(forecast.workload().workloadId());
            if (!forecast.workload().equals(workload.identity())) {
                return reject(forecast, null, null, Reason.WORKLOAD_NOT_REGISTERED);
            }
            state = workload.state();
            if (!workload.authorized()) {
                return reject(forecast, null, state, Reason.ACCESS_DENIED);
            }
            Topology topology = inputs.topology(workload.identity().applicationId());
            if (!topology.contains(workload.identity())) {
                return reject(forecast, null, state, Reason.WORKLOAD_NOT_REGISTERED);
            }
            policy = inputs.policy(workload.identity().workloadId());
        } catch (RejectedInput error) {
            return reject(forecast, null, state, error.reason());
        }
        if (!policy.isValid()) {
            return reject(forecast, null, state, Reason.INVALID_POLICY);
        }
        if (!policy.settings().enabled()) {
            return reject(forecast, policy, state, Reason.POLICY_DISABLED);
        }

        Instant lastSuccess = store.latestSuccess(forecast.workload().workloadId());
        now = clock.instant();
        rejection = decisions.forecastRejection(forecast, now);
        return rejection == null ? decisions.decide(forecast, policy, state, lastSuccess, now)
                : decisions.reject(forecast, policy, state, rejection, now);
    }

    private Plan reject(Forecast forecast, Policy policy, ReplicaState state, Reason reason) {
        return decisions.reject(forecast, policy, state, reason, clock.instant());
    }
}
