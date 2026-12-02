package org.prop.planning.domain;

import java.time.Instant;

import static org.prop.planning.domain.PlanningTypes.*;

public final class PlanLifecycle {

    private PlanLifecycle() {
    }

    public static boolean acceptsExecution(Status status, PublicationState publication) {
        return publication != PublicationState.NOT_SENT
                && (status == Status.PLANNED || status == Status.EXECUTING || terminal(status));
    }

    public static boolean terminal(Status status) {
        return status == Status.COMPLETED || status == Status.FAILED;
    }

    public static boolean expiresBeforeSend(Status status, PublicationState publication, Instant expiresAt, Instant now) {
        return status == Status.PLANNED && publication == PublicationState.NOT_SENT && !now.isBefore(expiresAt);
    }

    public static PublicationState afterDefiniteNonDelivery(PublicationState before, Status status) {
        // An outcome can arrive while the broker result is pending and proves possible delivery.
        return before == PublicationState.NOT_SENT && status == Status.PLANNED
                ? PublicationState.NOT_SENT : PublicationState.UNCERTAIN;
    }
}
