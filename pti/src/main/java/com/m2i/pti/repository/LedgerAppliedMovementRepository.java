package com.m2i.pti.repository;

import com.m2i.pti.domain.LedgerAppliedMovement;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LedgerAppliedMovementRepository extends JpaRepository<LedgerAppliedMovement, Long> {

    boolean existsByAccountAndCommitIndexAndSeq(String account, long commitIndex, int seq);

    List<LedgerAppliedMovement> findByReferenceOperation(String referenceOperation);
}
