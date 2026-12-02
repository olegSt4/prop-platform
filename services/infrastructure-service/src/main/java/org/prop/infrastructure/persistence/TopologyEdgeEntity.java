package org.prop.infrastructure.persistence;

import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "topology_edges")
class TopologyEdgeEntity {

    @Id
    UUID id;
    UUID applicationId;
    UUID sourceWorkloadId;
    UUID targetWorkloadId;

    protected TopologyEdgeEntity() {
    }

    TopologyEdgeEntity(UUID applicationId, UUID sourceWorkloadId, UUID targetWorkloadId) {
        this.id = UUID.randomUUID();
        this.applicationId = applicationId;
        this.sourceWorkloadId = sourceWorkloadId;
        this.targetWorkloadId = targetWorkloadId;
    }
}
