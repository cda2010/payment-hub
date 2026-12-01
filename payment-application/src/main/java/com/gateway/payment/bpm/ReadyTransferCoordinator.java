package com.gateway.payment.bpm;

import com.gateway.payment.common.domain.PaymentStatus;
import com.gateway.payment.events.DomainEventPublisher;
import com.gateway.payment.events.DomainEventTypes;
import com.gateway.payment.omnicanal.transfer.TransferOrderService;
import com.gateway.payment.payment.domain.PaymentTransaction;
import com.gateway.payment.payment.repository.PaymentTransactionRepository;
import com.gateway.payment.provider.ProviderExecutionResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.concurrent.Executor;

/**
 * Le débit est déjà commité par le callback. Le réveil ferme la pause
 * READY_TO_TRANSFER sans relancer le virement, puis aligne le dossier
 * sur l'activité atteinte : fin, ou écran qui retient encore le processus.
 */
@Component
public class ReadyTransferCoordinator {

    private static final Logger log = LoggerFactory.getLogger(ReadyTransferCoordinator.class);

    private final PaymentProcessSupport processSupport;
    private final GatewayProviderCallDelegate providerCall;
    private final Executor paymentFollowUpExecutor;
    private final ObjectProvider<ReadyTransferCoordinator> self;
    private final TransferOrderService transferOrders;
    private final PaymentTransactionRepository transactions;
    private final FlowableTaskStatusSynchronizer taskStatusSynchronizer;
    private final DomainEventPublisher domainEvents;

    public ReadyTransferCoordinator(
            PaymentProcessSupport processSupport,
            GatewayProviderCallDelegate providerCall,
            @Qualifier("taskExecutor") Executor paymentFollowUpExecutor,
            ObjectProvider<ReadyTransferCoordinator> self,
            TransferOrderService transferOrders,
            PaymentTransactionRepository transactions,
            FlowableTaskStatusSynchronizer taskStatusSynchronizer,
            DomainEventPublisher domainEvents
    ) {
        this.processSupport = processSupport;
        this.providerCall = providerCall;
        this.paymentFollowUpExecutor = paymentFollowUpExecutor;
        this.self = self;
        this.transferOrders = transferOrders;
        this.transactions = transactions;
        this.taskStatusSynchronizer = taskStatusSynchronizer;
        this.domainEvents = domainEvents;
    }

    public void order(PaymentTransaction tx) {
        transferOrders.enqueue(tx);
    }

    public void perform(String paymentId) {
        if (processSupport.findActivityExecutionId(paymentId, PaymentProcessSupport.READY_TO_TRANSFER) == null) {
            return;
        }
        transferOrders.enqueue(paymentId);
    }

    public void finish(String paymentId, ProviderExecutionResult result) {
        try {
            providerCall.recordTransfer(paymentId, result);
        } catch (RuntimeException ex) {
            log.warn("dossier du virement {} non ecrit : {}", paymentId, ex.toString());
        }
        self.getObject().wake(paymentId);
    }

    @Transactional
    public void wake(String paymentId) {
        String executionId = processSupport.findActivityExecutionId(
                paymentId, PaymentProcessSupport.READY_TO_TRANSFER);
        if (executionId == null) {
            return;
        }
        processSupport.trigger(executionId);
        transactions.findByPaymentId(paymentId).ifPresent(tx -> {
            taskStatusSynchronizer.syncAfterTransition(tx);
            if (tx.getStatus() == PaymentStatus.SUCCESS) {
                domainEvents.paymentTerminal(tx, DomainEventTypes.PAYMENT_SUCCEEDED);
            }
        });
    }
}
