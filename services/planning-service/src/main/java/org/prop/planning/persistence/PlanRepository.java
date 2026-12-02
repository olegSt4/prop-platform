package org.prop.planning.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.domain.Sort;

import org.prop.planning.domain.PlanningTypes.Status;

interface PlanRepository extends JpaRepository<PlanEntity, UUID>, JpaSpecificationExecutor<PlanEntity> {

    Optional<PlanEntity> findByForecastId(UUID forecastId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PlanEntity p where p.planId = :id")
    Optional<PlanEntity> lockById(UUID id);

    default List<PlanEntity> search(UUID correlationId, UUID workloadId) {
        Specification<PlanEntity> filter = Specification.unrestricted();
        if (correlationId != null) {
            filter = filter.and((row, query, criteria) -> criteria.equal(row.get("correlationId"), correlationId));
        }
        if (workloadId != null) {
            filter = filter.and((row, query, criteria) -> criteria.equal(row.get("workloadId"), workloadId));
        }
        return findAll(filter, Sort.by("createdAt", "planId"));
    }

    Optional<PlanEntity> findFirstByWorkloadIdAndStatusOrderByCompletedAtDesc(UUID workloadId, Status status);

    default Instant latestSuccess(UUID workloadId) {
        return findFirstByWorkloadIdAndStatusOrderByCompletedAtDesc(workloadId, Status.COMPLETED)
                .map(row -> row.completedAt).orElse(null);
    }
}
