package com.m2i.pti.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.io.Serializable;

@Entity
@Table(name = "ledger_applied_movement", uniqueConstraints = {
        @UniqueConstraint(name = "uk_ledger_applied_movement", columnNames = {"account", "commit_index", "seq"})
})
public class LedgerAppliedMovement implements Serializable {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 160)
    private String account;

    @Column(name = "commit_index", nullable = false)
    private long commitIndex;

    @Column(nullable = false)
    private int seq;

    @Column(name = "reference_operation", length = 128)
    private String referenceOperation;

    @Column(name = "transaction_compte_pti_id")
    private Long transactionComptePtiId;

    public Long getId() {
        return id;
    }

    public String getAccount() {
        return account;
    }

    public void setAccount(String account) {
        this.account = account;
    }

    public long getCommitIndex() {
        return commitIndex;
    }

    public void setCommitIndex(long commitIndex) {
        this.commitIndex = commitIndex;
    }

    public int getSeq() {
        return seq;
    }

    public void setSeq(int seq) {
        this.seq = seq;
    }

    public String getReferenceOperation() {
        return referenceOperation;
    }

    public void setReferenceOperation(String referenceOperation) {
        this.referenceOperation = referenceOperation;
    }

    public Long getTransactionComptePtiId() {
        return transactionComptePtiId;
    }

    public void setTransactionComptePtiId(Long transactionComptePtiId) {
        this.transactionComptePtiId = transactionComptePtiId;
    }
}
