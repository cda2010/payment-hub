package com.m2i.pti.service;

import com.m2i.pti.domain.Compte;
import com.m2i.pti.domain.CompteAutre;
import com.m2i.pti.domain.LedgerAppliedMovement;
import com.m2i.pti.domain.Operation;
import com.m2i.pti.domain.TransactionComptePti;
import com.m2i.pti.domain.enumeration.EtatValidite;
import com.m2i.pti.domain.enumeration.TypeTransactionCompte;
import com.m2i.pti.repository.CompteAutreRepository;
import com.m2i.pti.repository.CompteRepository;
import com.m2i.pti.repository.LedgerAppliedMovementRepository;
import com.m2i.pti.repository.OperationRepository;
import com.m2i.pti.repository.TransactionComptePtiRepository;
import com.m2i.pti.service.dto.LedgerMovementEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.IncorrectResultSizeDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.List;

@Service
public class LedgerProjectionService {

    private final Logger log = LoggerFactory.getLogger(LedgerProjectionService.class);
    private final LedgerAppliedMovementRepository appliedRepository;
    private final CompteRepository compteRepository;
    private final CompteAutreRepository compteAutreRepository;
    private final TransactionComptePtiRepository transactionRepository;
    private final OperationRepository operationRepository;

    public LedgerProjectionService(LedgerAppliedMovementRepository appliedRepository, CompteRepository compteRepository, CompteAutreRepository compteAutreRepository, TransactionComptePtiRepository transactionRepository, OperationRepository operationRepository) {
        this.appliedRepository = appliedRepository;
        this.compteRepository = compteRepository;
        this.compteAutreRepository = compteAutreRepository;
        this.transactionRepository = transactionRepository;
        this.operationRepository = operationRepository;
    }

    @Transactional
    public void apply(LedgerMovementEvent event) {
        if (event == null || event.getMovements() == null) {
            return;
        }
        List<LedgerMovementEvent.Movement> movements = event.getMovements();
        movements.sort(Comparator.comparingInt(LedgerMovementEvent.Movement::getSeq));
        for (LedgerMovementEvent.Movement movement : movements) {
            applyOne(event.getCommitIndex(), movement);
        }
    }

    @Transactional
    public void link(String reference, Operation operation) {
        if (reference == null || operation == null || operation.getId() == null) {
            return;
        }
        for (LedgerAppliedMovement applied : appliedRepository.findByReferenceOperation(reference)) {
            if (applied.getTransactionComptePtiId() == null) {
                continue;
            }
            transactionRepository.findById(applied.getTransactionComptePtiId()).ifPresent(transaction -> {
                if (transaction.getOperation() == null) {
                    transaction.setOperation(operation);
                    transactionRepository.save(transaction);
                }
            });
        }
    }

    private void applyOne(long commitIndex, LedgerMovementEvent.Movement movement) {
        if (movement.getAccount() == null || appliedRepository.existsByAccountAndCommitIndexAndSeq(movement.getAccount(), commitIndex, movement.getSeq())) {
            return;
        }
        Compte compte = compte(movement.getAccount());
        Long transactionId = null;
        if (compte != null && compte.getCompteAutre() != null && movement.getBalanceAfter() != null) {
            CompteAutre compteAutre = compte.getCompteAutre();
            compteAutre.setSolde(movement.getBalanceAfter());
            compteAutre.setDateDerniereTransaction(ZonedDateTime.now());
            compteAutreRepository.save(compteAutre);
            transactionId = trace(compte, movement);
        } else {
            log.warn("mouvement moteur sans compte PTI {}", movement.getAccount());
        }
        LedgerAppliedMovement applied = new LedgerAppliedMovement();
        applied.setAccount(movement.getAccount());
        applied.setCommitIndex(commitIndex);
        applied.setSeq(movement.getSeq());
        applied.setReferenceOperation(movement.getOperation());
        applied.setTransactionComptePtiId(transactionId);
        appliedRepository.save(applied);
    }

    private Long trace(Compte compte, LedgerMovementEvent.Movement movement) {
        TypeTransactionCompte type = switch (movement.getDirection() == null ? "" : movement.getDirection()) {
            case "DEBIT" -> TypeTransactionCompte.DEBIT;
            case "CREDIT" -> TypeTransactionCompte.CREDIT;
            default -> null;
        };
        if (type == null || movement.getAmount() == null) {
            return null;
        }
        TransactionComptePti transaction = new TransactionComptePti();
        transaction.setCompteAutre(compte.getCompteAutre());
        transaction.setCompteAutreOp(counterpart(movement.getCounterparty()));
        transaction.setMontant(movement.getAmount());
        transaction.setType(type);
        transaction.setEtat(EtatValidite.VALIDE);
        transaction.setDate(ZonedDateTime.now());
        transaction.setSoldeCourant(movement.getBalanceBefore());
        transaction.setSoldeApres(movement.getBalanceAfter());
        transaction.setOperation(operation(movement.getOperation()));
        return transactionRepository.save(transaction).getId();
    }

    private Compte compte(String account) {
        int split = account.indexOf(':');
        if (split <= 0 || split == account.length() - 1) {
            return null;
        }
        try {
            return compteRepository.findByValeurCompteAndCodeFse(account.substring(split + 1), account.substring(0, split));
        } catch (IncorrectResultSizeDataAccessException error) {
            log.warn("plusieurs comptes pour {}", account);
            return null;
        }
    }

    private CompteAutre counterpart(String account) {
        Compte compte = account == null || account.isBlank() ? null : compte(account);
        return compte == null ? null : compte.getCompteAutre();
    }

    private Operation operation(String reference) {
        if (reference == null || reference.isBlank()) {
            return null;
        }
        try {
            return operationRepository.findByCodeOperationExterne(reference);
        } catch (RuntimeException error) {
            log.warn("référence d'opération illisible {} : {}", reference, error.toString());
            return null;
        }
    }
}
