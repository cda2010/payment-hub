package com.gateway.payment.omnicanal.transfer;

import com.gateway.payment.common.domain.PaymentStatus;
import com.gateway.payment.events.DomainEventTypes;
import com.gateway.payment.events.OutboxKafkaPublisher;
import com.gateway.payment.events.domain.DomainOutbox;
import com.gateway.payment.events.domain.OutboxStatus;
import com.gateway.payment.events.repository.DomainOutboxRepository;
import com.gateway.payment.payment.domain.PaymentTransaction;
import com.gateway.payment.payment.repository.PaymentTransactionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Republie le même ordre si le rappel n'est pas arrivé. La référence empêche un second virement.
 */
@Component
public class TransferReconciler {

    private static final Logger log = LoggerFactory.getLogger(TransferReconciler.class);
    private static final int MAX_REPUBLISH = 5;

    private final DomainOutboxRepository outbox;
    private final PaymentTransactionRepository transactions;
    private final OutboxKafkaPublisher kafka;

    public TransferReconciler(
            DomainOutboxRepository outbox,
            PaymentTransactionRepository transactions,
            OutboxKafkaPublisher kafka
    ) {
        this.outbox = outbox;
        this.transactions = transactions;
        this.kafka = kafka;
    }

    @Scheduled(fixedDelayString = "${gateway.transfer.reconcile-delay-ms:20000}")
    public void republishSilent() {
        Instant limit = Instant.now().minus(45, ChronoUnit.SECONDS);
        for (DomainOutbox row : outbox.findByEventTypeAndStatus(
                DomainEventTypes.OMNICANAL_TRANSFER_REQUESTED,
                OutboxStatus.SENT,
                PageRequest.of(0, 50))) {
            if (row.getPublishedAt() == null || row.getPublishedAt().isAfter(limit)) {
                continue;
            }
            int republished = republishCount(row.getLastError());
            if (republished >= MAX_REPUBLISH) {
                continue;
            }
            PaymentTransaction tx = transactions.findByPaymentId(row.getAggregateId()).orElse(null);
            if (tx == null || tx.getStatus() != PaymentStatus.WAITING_CALLBACK) {
                continue;
            }
            try {
                kafka.publishTransfer(row);
                row.setPublishedAt(Instant.now());
                row.setLastError("republish=" + (republished + 1));
                outbox.save(row);
            } catch (RuntimeException ex) {
                log.warn("rejeu de l'ordre {} non publié : {}", row.getAggregateId(), ex.toString());
            }
        }
    }

    private static int republishCount(String lastError) {
        if (lastError == null || !lastError.startsWith("republish=")) {
            return 0;
        }
        try {
            return Integer.parseInt(lastError.substring("republish=".length()));
        } catch (NumberFormatException ex) {
            return 0;
        }
    }
}
