package org.prop.infrastructure.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface TopologyEdgeRepository extends JpaRepository<TopologyEdgeEntity, UUID> {
    List<TopologyEdgeEntity> findAllByApplicationId(UUID applicationId);
}
