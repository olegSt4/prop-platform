package org.prop.infrastructure.persistence;

import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "clusters")
class ClusterEntity {

    @Id
    UUID id;
    String clusterRef;
    String name;

    protected ClusterEntity() {
    }

    ClusterEntity(String clusterRef, String name) {
        this.id = UUID.randomUUID();
        this.clusterRef = clusterRef;
        this.name = name;
    }
}
