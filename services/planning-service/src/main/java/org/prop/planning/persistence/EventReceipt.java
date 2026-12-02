package org.prop.planning.persistence;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "planning_event_receipt")
class EventReceipt {

    @Id UUID eventId;
    @Column(nullable = false) UUID planId;
    @Column(nullable = false, columnDefinition = "text") String envelope;

    protected EventReceipt() {
    }

    EventReceipt(UUID eventId, UUID planId, String envelope) {
        this.eventId = eventId;
        this.planId = planId;
        this.envelope = envelope;
    }
}
