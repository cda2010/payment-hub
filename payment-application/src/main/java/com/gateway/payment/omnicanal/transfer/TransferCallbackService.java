package com.gateway.payment.omnicanal.transfer;

import com.gateway.payment.bpm.GatewayProviderCallDelegate;
import com.gateway.payment.common.domain.PaymentStatus;
import com.gateway.payment.common.exception.BusinessException;
import com.gateway.payment.payment.domain.PaymentEvent;
import com.gateway.payment.payment.domain.PaymentTransaction;
import com.gateway.payment.payment.repository.PaymentEventRepository;
import com.gateway.payment.payment.repository.PaymentTransactionRepository;
import com.gateway.payment.provider.ProviderExecutionResult;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Seul passage à l'état final. Un rappel déjà appliqué est accepté sans second virement.
 */
@Service
public class TransferCallbackService {

    private final PaymentTransactionRepository transactions;
    private final PaymentEventRepository events;
    private final GatewayProviderCallDelegate providerCall;

    public TransferCallbackService(
            PaymentTransactionRepository transactions,
            PaymentEventRepository events,
            GatewayProviderCallDelegate providerCall
    ) {
        this.transactions = transactions;
        this.events = events;
        this.providerCall = providerCall;
    }

    @Transactional
    public void apply(String paymentId, boolean success, String codeErr, String message, String providerReference) {
        PaymentTransaction tx = transactions.findByPaymentId(paymentId)
                .orElseThrow(() -> new BusinessException(
                        "PAYMENT_NOT_FOUND", "Paiement introuvable: " + paymentId, HttpStatus.NOT_FOUND));
        if (success) {
            if (tx.getStatus() == PaymentStatus.SUCCESS) {
                return;
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("codeErr", codeErr == null ? "0" : codeErr);
            if (message != null) {
                body.put("msg", message);
            }
            ProviderExecutionResult result = ProviderExecutionResult.builder()
                    .success(true)
                    .providerStatus(codeErr)
                    .providerMessage(message)
                    .providerReference(providerReference != null ? providerReference : paymentId)
                    .responseBody(body)
                    .build();
            providerCall.recordTransfer(paymentId, result);
            return;
        }
        if (tx.getStatus() == PaymentStatus.FAILED || tx.getStatus() == PaymentStatus.SUCCESS) {
            return;
        }
        if (tx.applyStatus(PaymentStatus.FAILED)) {
            tx.setCompletedAt(Instant.now());
            tx.setCurrentStep("FAILURE");
            tx.setErrorCode(codeErr == null || codeErr.isBlank() ? "OMNICANAL_REJECTED" : codeErr);
            tx.setErrorMessage(message == null || message.isBlank() ? "Virement refusé" : message);
            transactions.save(tx);
            events.save(PaymentEvent.builder()
                    .paymentId(paymentId)
                    .eventType("FAILED")
                    .message(tx.getErrorMessage())
                    .build());
        }
    }
}
