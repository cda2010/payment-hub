package com.m2i.pti.service;

import com.m2i.pti.domain.Compte;
import com.m2i.pti.domain.Operation;
import com.m2i.pti.domain.enumeration.StatutOperation;
import com.m2i.pti.repository.CompteRepository;
import com.m2i.pti.repository.OperationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.ZonedDateTime;

@Service
public class LedgerOperationRecorder {

    private final Logger log = LoggerFactory.getLogger(LedgerOperationRecorder.class);
    private final OperationRepository operationRepository;
    private final CompteRepository compteRepository;
    private final LedgerProjectionService projection;
    private final TransactionTemplate transactions;
    @PersistenceContext
    private EntityManager entityManager;

    public LedgerOperationRecorder(OperationRepository operationRepository, CompteRepository compteRepository, LedgerProjectionService projection, PlatformTransactionManager manager) {
        this.operationRepository = operationRepository;
        this.compteRepository = compteRepository;
        this.projection = projection;
        this.transactions = new TransactionTemplate(manager);
    }

    @Async("ledgerOperationExecutor")
    public void record(Long debitId, Long creditId, String codeOperation, String reference, String description, BigDecimal montant) {
        try {
            transactions.executeWithoutResult(status -> write(debitId, creditId, codeOperation, reference, description, montant));
        } catch (RuntimeException error) {
            log.warn("enregistrement de l'opération {} : {}", reference, error.toString());
        }
    }

    private void write(Long debitId, Long creditId, String codeOperation, String reference, String description, BigDecimal montant) {
        try {
            entityManager.createNativeQuery("SET LOCAL synchronous_commit TO OFF").executeUpdate();
            if (dejaEnregistree(reference, debitId, creditId, montant)) {
                projection.link(reference, operationRepository.findByCodeOperationExterne(reference));
                return;
            }
            Operation operation = new Operation();
            operation.setCodeExterne(reference);
            operation.setMotif(description);
            operation.setDescription(description);
            operation.setDateOperation(ZonedDateTime.now());
            operation.setCodeOperation(codeOperation);
            operation.setStatut(StatutOperation.PAYE);
            operation.setMontantOp(montant);
            operation.setCompteSrc(compteRepository.getReferenceById(debitId));
            operation.setCompteDest(compteRepository.getReferenceById(creditId));
            Operation saved = operationRepository.save(operation);
            projection.link(reference, saved);
        } catch (RuntimeException error) {
            log.warn("enregistrement de l'opération {} : {}", reference, error.toString());
        }
    }

    private boolean dejaEnregistree(String reference, Long debitId, Long creditId, BigDecimal montant) {
        Operation existing;
        try {
            existing = operationRepository.findByCodeOperationExterne(reference);
        } catch (RuntimeException error) {
            return false;
        }
        if (existing == null || !StatutOperation.PAYE.equals(existing.getStatut()) || existing.getMontantOp() == null) {
            return false;
        }
        Compte debit = existing.getCompteSrc();
        Compte credit = existing.getCompteDest();
        return existing.getMontantOp().compareTo(montant) == 0
                && debit != null && debitId.equals(debit.getId())
                && credit != null && creditId.equals(credit.getId());
    }
}
