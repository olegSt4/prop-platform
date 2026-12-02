package org.prop.policy.persistence;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface PolicyRepository extends JpaRepository<PolicyEntity, UUID> {

    boolean existsByWorkloadId(UUID workloadId);

    Optional<PolicyEntity> findByWorkloadId(UUID workloadId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select policy from PolicyEntity policy where policy.workloadId = :workloadId")
    Optional<PolicyEntity> lockByWorkloadId(UUID workloadId);
}
