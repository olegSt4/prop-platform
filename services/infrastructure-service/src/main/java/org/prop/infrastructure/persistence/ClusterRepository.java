package org.prop.infrastructure.persistence;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface ClusterRepository extends JpaRepository<ClusterEntity, UUID> {
    boolean existsByClusterRef(String clusterRef);
}
