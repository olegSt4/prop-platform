package org.prop.infrastructure.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

interface WorkloadRepository extends JpaRepository<WorkloadEntity, UUID>, JpaSpecificationExecutor<WorkloadEntity> {
    List<WorkloadEntity> findAllByApplicationId(UUID applicationId);
}
