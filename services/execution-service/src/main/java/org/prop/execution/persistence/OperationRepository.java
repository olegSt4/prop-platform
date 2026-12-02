package org.prop.execution.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import static org.prop.execution.domain.ExecutionTypes.Status;

interface OperationRepository extends JpaRepository<ScalingOperation, UUID>, JpaSpecificationExecutor<ScalingOperation> {

    Optional<ScalingOperation> findByPlanId(UUID planId);

    Optional<ScalingOperation> findFirstByWorkloadIdAndStatusOrderByCompletedAtDesc(UUID workloadId, Status status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select operation from ScalingOperation operation where operation.operationId = :id")
    Optional<ScalingOperation> lockById(UUID id);

    default List<ScalingOperation> search(UUID planId, UUID workloadId) {
        Specification<ScalingOperation> filter = Specification.unrestricted();
        if (planId != null) {
            filter = filter.and((row, query, criteria) -> criteria.equal(row.get("planId"), planId));
        }
        if (workloadId != null) {
            filter = filter.and((row, query, criteria) -> criteria.equal(row.get("workloadId"), workloadId));
        }
        return findAll(filter, Sort.by("createdAt", "operationId"));
    }
}
