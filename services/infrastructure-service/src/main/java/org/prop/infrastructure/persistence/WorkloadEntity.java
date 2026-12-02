package org.prop.infrastructure.persistence;

import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "managed_workloads")
class WorkloadEntity {

    @Id
    UUID id;
    UUID clusterId;
    UUID applicationId;
    String namespace;
    String deploymentName;

    protected WorkloadEntity() {
    }

    WorkloadEntity(UUID clusterId, UUID applicationId, String namespace, String deploymentName) {
        this.id = UUID.randomUUID();
        this.clusterId = clusterId;
        this.applicationId = applicationId;
        this.namespace = namespace;
        this.deploymentName = deploymentName;
    }
}
