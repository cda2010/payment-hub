package com.gateway.payment.omnicanal.transfer;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gateway.payment.bpm.PaymentProcessSupport;
import com.gateway.payment.catalog.bpmn.BpmnStepAttributes;
import com.gateway.payment.catalog.capability.CapabilityCodes;
import com.gateway.payment.catalog.omnicanal.OmnicanalCatalogInvocationService;
import com.gateway.payment.common.domain.PaymentStatus;
import com.gateway.payment.common.exception.BusinessException;
import com.gateway.payment.events.DomainEventPublisher;
import com.gateway.payment.events.DomainEventTypes;
import com.gateway.payment.events.domain.OutboxStatus;
import com.gateway.payment.events.repository.DomainOutboxRepository;
import com.gateway.payment.omnicanal.external.ExternalPresentationRequest;
import com.gateway.payment.payment.domain.PaymentTransaction;
import com.gateway.payment.payment.repository.PaymentTransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Enregistre l'ordre de virement dans PostgreSQL. Kafka n'est pas contacté ici.
 */
@Service
public class TransferOrderService {

    private final PaymentTransactionRepository transactions;
    private final DomainOutboxRepository outbox;
    private final DomainEventPublisher events;
    private final OmnicanalCatalogInvocationService omnicanal;
    private final PaymentProcessSupport processes;
    private final ObjectMapper objectMapper;

    public TransferOrderService(
            PaymentTransactionRepository transactions,
            DomainOutboxRepository outbox,
            DomainEventPublisher events,
            OmnicanalCatalogInvocationService omnicanal,
            PaymentProcessSupport processes,
            ObjectMapper objectMapper
    ) {
        this.transactions = transactions;
        this.outbox = outbox;
        this.events = events;
        this.omnicanal = omnicanal;
        this.processes = processes;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void enqueue(String paymentId) {
        PaymentTransaction tx = transactions.findByPaymentId(paymentId)
                .orElseThrow(() -> new BusinessException("PAYMENT_NOT_FOUND", "Paiement introuvable: " + paymentId));
        enqueue(tx);
    }

    @Transactional
    public void enqueue(PaymentTransaction tx) {
        String paymentId = tx.getPaymentId();
        Map<String, Object> context = readContext(tx);
        if (tx.getStatus() == PaymentStatus.SUCCESS
                || Boolean.TRUE.equals(context.get("partnerTransferDone"))) {
            return;
        }
        boolean alreadyOrdered = outbox.existsByAggregateIdAndEventTypeAndStatusIn(
                paymentId,
                DomainEventTypes.OMNICANAL_TRANSFER_REQUESTED,
                EnumSet.of(OutboxStatus.PENDING, OutboxStatus.SENT));
        if (tx.getStatus() == PaymentStatus.WAITING_CALLBACK && alreadyOrdered) {
            return;
        }

        BpmnStepAttributes operation = processes.activityAttributes(
                paymentId, PaymentProcessSupport.READY_TO_TRANSFER);
        String capability = operation.capability() != null
                ? operation.capability()
                : CapabilityCodes.EXECUTE_TRANSFER;
        String operationCode = operation.operation() != null ? operation.operation() : "TRANSFERT";
        Map<String, Object> orderContext = new HashMap<>(context);
        orderContext.put("partnerCapability", capability);
        ExternalPresentationRequest request = omnicanal.prepareExternalPresentation(tx, orderContext)
                .orElseThrow(() -> new BusinessException(
                        "EXTERNAL_OMNICANAL_DISABLED",
                        "Ordre de virement omnicanal indisponible"));
        if (tx.applyStatus(PaymentStatus.WAITING_CALLBACK)) {
            tx.setCurrentStep("WAIT_CONFIRMATION");
            context.put("waitMessage", waitMessage(capability));
            context.put("partnerCapability", capability);
            context.put("partnerOperation", operationCode);
            tx.setContextJson(writeJson(context));
            transactions.save(tx);
        }
        if (!alreadyOrdered) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("paymentId", paymentId);
            payload.put("capability", capability);
            payload.put("operation", operationCode);
            payload.put("request", request);
            events.publish(
                    DomainEventTypes.OMNICANAL_TRANSFER_REQUESTED,
                    "payment",
                    paymentId,
                    tx.getTenantId(),
                    payload);
        }
    }

    private static String waitMessage(String capability) {
        return switch (capability) {
            case CapabilityCodes.EXECUTE_CASHOUT -> "Retrait en cours de confirmation";
            case CapabilityCodes.EXECUTE_CASHIN -> "Dépôt en cours de confirmation";
            default -> "Virement en cours de confirmation";
        };
    }

    private Map<String, Object> readContext(PaymentTransaction tx) {
        if (tx.getContextJson() == null || tx.getContextJson().isBlank()) {
            return new HashMap<>();
        }
        try {
            return objectMapper.readValue(tx.getContextJson(), new TypeReference<>() {});
        } catch (Exception e) {
            return new HashMap<>();
        }
    }

    private String writeJson(Map<String, Object> context) {
        try {
            return objectMapper.writeValueAsString(context);
        } catch (Exception e) {
            throw new BusinessException("CONTEXT_WRITE_FAILED", "Contexte du paiement illisible");
        }
    }
}
