package org.prop.infrastructure.persistence;

import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "applications")
class ApplicationEntity {

    @Id
    UUID id;
    UUID clusterId;
    String name;

    protected ApplicationEntity() {
    }

    ApplicationEntity(UUID clusterId, String name) {
        this.id = UUID.randomUUID();
        this.clusterId = clusterId;
        this.name = name;
    }
}
