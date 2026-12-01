package com.gateway.payment.bpm;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gateway.payment.catalog.bpmn.BpmnStepAttributes;
import com.gateway.payment.catalog.bpmn.CatalogStepBindings;
import com.gateway.payment.catalog.capability.CapabilityDispatcher;
import com.gateway.payment.catalog.capability.CapabilityExecutionContext;
import com.gateway.payment.catalog.capability.CapabilityResult;
import com.gateway.payment.catalog.capability.ProviderCapabilitySupport;
import com.gateway.payment.catalog.casting.CatalogBindingDefinition;
import com.gateway.payment.catalog.casting.CatalogUiBindingResolver;
import com.gateway.payment.common.domain.PaymentStatus;
import com.gateway.payment.common.exception.BusinessException;
import com.gateway.payment.payment.domain.PaymentEvent;
import com.gateway.payment.payment.domain.PaymentTransaction;
import com.gateway.payment.payment.repository.PaymentEventRepository;
import com.gateway.payment.payment.repository.PaymentTransactionRepository;
import com.gateway.payment.provider.ProviderExecutionResult;
import com.gateway.payment.settlement.PaymentSettlementService;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.JavaDelegate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * Appel fournisseur depuis une serviceTask BPMN — délègue aux capabilities INVOKE
 * ({@code GENERATE_OTP}, {@code PAY_BILL}, {@code EXECUTE_TRANSFER}, …) quand résolues.
 */
@Component("gatewayProviderCallDelegate")
public class GatewayProviderCallDelegate implements JavaDelegate {

    private static final Logger log = LoggerFactory.getLogger(GatewayProviderCallDelegate.class);

    private final PaymentTransactionRepository transactionRepository;
    private final PaymentEventRepository eventRepository;
    private final ObjectMapper objectMapper;
    private final CatalogUiBindingResolver uiBindingResolver;
    private final ProviderCallOperationRegistry operationRegistry;
    private final CapabilityDispatcher capabilityDispatcher;
    private final ProviderCapabilitySupport providerCapabilitySupport;
    private final CatalogProviderInvoker catalogProviderInvoker;
    private final ProviderResponseContextMerger responseContextMerger;
    private final PaymentSettlementService settlement;

    public GatewayProviderCallDelegate(
            PaymentTransactionRepository transactionRepository,
            PaymentEventRepository eventRepository,
            ObjectMapper objectMapper,
            CatalogUiBindingResolver uiBindingResolver,
            ProviderCallOperationRegistry operationRegistry,
            CapabilityDispatcher capabilityDispatcher,
            ProviderCapabilitySupport providerCapabilitySupport,
            CatalogProviderInvoker catalogProviderInvoker,
            ProviderResponseContextMerger responseContextMerger,
            PaymentSettlementService settlement
    ) {
        this.transactionRepository = transactionRepository;
        this.eventRepository = eventRepository;
        this.objectMapper = objectMapper;
        this.uiBindingResolver = uiBindingResolver;
        this.operationRegistry = operationRegistry;
        this.capabilityDispatcher = capabilityDispatcher;
        this.providerCapabilitySupport = providerCapabilitySupport;
        this.catalogProviderInvoker = catalogProviderInvoker;
        this.responseContextMerger = responseContextMerger;
        this.settlement = settlement;
    }

    /**
     * Virement hors transaction de parcours. SUCCESS est écrit dans PostgreSQL
     * avant le retour au client. Le contexte et les événements suivent ensuite.
     *
     * @return null si le virement est déjà acquis
     */
    public ProviderExecutionResult executeForPayment(String paymentId, Map<String, Object> processVariables) {
        PaymentTransaction tx = transactionRepository.findByPaymentId(paymentId)
                .orElseThrow(() -> new BusinessException("PAYMENT_NOT_FOUND", "Paiement introuvable: " + paymentId));
        Map<String, Object> context = readContext(tx);
        if (tx.getStatus() == PaymentStatus.SUCCESS
                || Boolean.TRUE.equals(context.get("partnerTransferDone"))) {
            return null;
        }

        ProviderExecutionResult result = catalogProviderInvoker.invoke(
                tx, "EXECUTE_TRANSFER", "TRANSFERT", Map.of(), context);
        if (result.isTimedOut()) {
            throw new BusinessException("PROVIDER_TIMEOUT", "Timeout fournisseur — statut à vérifier");
        }
        if (!result.isSuccess()) {
            String message = result.getProviderMessage() != null ? result.getProviderMessage() : "Échec fournisseur";
            throw new BusinessException("PROVIDER_FAILED", message);
        }

        if (result.getProviderReference() != null) {
            tx.setProviderReference(result.getProviderReference());
        }
        if (tx.applyStatus(PaymentStatus.SUCCESS)) {
            tx.setCompletedAt(Instant.now());
            tx.setCurrentStep("SUCCESS");
        }
        transactionRepository.save(tx);
        return result;
    }

    /**
     * Enregistre la confirmation du partenaire. Le statut du dossier suit le processus :
     * le réveil le passe à succès s'il se termine, ou à l'écran suivant s'il reste une tâche.
     */
    public void recordTransfer(String paymentId, ProviderExecutionResult result) {
        if (result == null) {
            return;
        }
        PaymentTransaction tx = transactionRepository.findByPaymentId(paymentId).orElse(null);
        if (tx == null) {
            return;
        }
        Map<String, Object> context = readContext(tx);
        if (Boolean.TRUE.equals(context.get("partnerTransferDone"))) {
            return;
        }
        context.put("partnerTransferDone", true);
        context.put("catalogCapability", "EXECUTE_TRANSFER");
        context.put("catalogOperation", "TRANSFERT");
        if (result.getResponseBody() != null) {
            responseContextMerger.merge(tx, context, "TRANSFERT", result.getResponseBody(), new HashMap<>());
        }
        if (result.getProviderReference() != null) {
            tx.setProviderReference(result.getProviderReference());
        }
        tx.setContextJson(writeJson(context));
        transactionRepository.save(tx);
        addEvent(paymentId, "API_CALL", "Appel TRANSFERT");
        addEvent(paymentId, "OMNICANAL_TRANSFER", "EXECUTE_TRANSFER via Omnicanal");
        addEvent(paymentId, "SUCCESS", "Confirmation fournisseur");
        settlement.onSuccess(tx);
    }

    @Override
    public void execute(DelegateExecution execution) {
        String paymentId = stringVar(execution, PaymentProcessSupport.VAR_PAYMENT_ID);
        executeCall(
                paymentId,
                execution.getVariables(),
                execution::setVariable,
                execution.getCurrentActivityId(),
                BpmnStepAttributes.of(execution),
                false);
    }

    private void executeCall(
            String paymentId,
            Map<String, Object> processVariables,
            BiConsumer<String, Object> setVariable,
            String activityId,
            BpmnStepAttributes stepAttributes,
            boolean externalCall
    ) {
        if (paymentId == null || paymentId.isBlank()) {
            throw new BusinessException("PAYMENT_ID_MISSING", "paymentId manquant dans le processus");
        }
        PaymentTransaction tx = transactionRepository.findByPaymentId(paymentId)
                .orElseThrow(() -> new BusinessException("PAYMENT_NOT_FOUND", "Paiement introuvable: " + paymentId));

        String stepCode = activityId != null ? activityId : "SERVICE";
        Map<String, Object> context = readContext(tx);
        if ("EXECUTE_TRANSFER".equals(stepCode)
                && (tx.getStatus() == PaymentStatus.SUCCESS
                || Boolean.TRUE.equals(context.get("partnerTransferDone")))) {
            setVariable.accept("providerSuccess", true);
            return;
        }
        if (processVariables != null) {
            processVariables.forEach((k, v) -> {
                if (v != null && !"otp".equalsIgnoreCase(k)) {
                    context.put(k, v);
                }
            });
        }

        CatalogBindingDefinition binding = CatalogStepBindings.merge(
                uiBindingResolver.findInvokeBinding(context, activityId).orElse(null),
                stepAttributes != null ? stepAttributes : BpmnStepAttributes.EMPTY,
                stepCode);
        String operationHint = resolveOperationHint(processVariables, binding, activityId);

        Map<String, Object> input = new HashMap<>();
        Object otp = processVariables != null ? processVariables.get("otp") : null;
        if (otp == null) {
            otp = context.get("otp");
        }
        if (otp != null) {
            input.put("otp", otp);
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> catalogConfiguration = context.get("catalogConfiguration") instanceof Map<?, ?> m
                ? (Map<String, Object>) m
                : Map.of();

        CapabilityResult capability = capabilityDispatcher.tryExecute(
                paymentId,
                stepCode,
                tx,
                context,
                binding,
                catalogConfiguration,
                input,
                operationHint,
                setVariable
        );

        if (!capability.handled()) {
            // Opération hors mapping capability → invoke générique (compat)
            Map<String, Object> params = new LinkedHashMap<>();
            if (binding != null && binding.params() != null) {
                params.putAll(binding.params());
            }
            CapabilityExecutionContext execCtx = new CapabilityExecutionContext(
                    paymentId, stepCode, tx, context, params, input, binding, setVariable);
            capability = providerCapabilitySupport.invoke(execCtx, operationHint);
            context.put("catalogCapability", "RAW_OPERATION:" + operationHint);
        }

        capabilityDispatcher.applyVars(capability, setVariable);
        for (CapabilityResult.CapabilityEvent ev : capability.events()) {
            addEvent(paymentId, ev.type(), ev.message());
        }
        capabilityDispatcher.applyTerminal(tx, context, capability);
        if (capability.terminal() == CapabilityResult.TerminalEffect.OTP_REQUIRED) {
            // L'écran de saisie est la userTask suivante. Une exception annule aussi le récap.
            tx.setContextJson(writeJson(context));
            transactionRepository.save(tx);
            setVariable.accept("providerSuccess", true);
            log.info("Flowable OTP generated paymentId={} step={}", paymentId, stepCode);
            return;
        }
        if (externalCall) {
            context.put("partnerTransferDone", true);
            if (tx.applyStatus(PaymentStatus.SUCCESS)) {
                tx.setCompletedAt(Instant.now());
                tx.setCurrentStep("SUCCESS");
            }
        }
        tx.setContextJson(writeJson(context));
        transactionRepository.save(tx);
        setVariable.accept("providerSuccess", true);
        log.info("Flowable provider capability ok paymentId={} step={} capability={} opHint={}",
                paymentId, stepCode, context.get("catalogCapability"), operationHint);
    }

    private String resolveOperationHint(
            Map<String, Object> processVariables,
            CatalogBindingDefinition binding,
            String activityId
    ) {
        String operationCode = processVariables != null && processVariables.get("operationCode") != null
                ? String.valueOf(processVariables.get("operationCode"))
                : null;
        if (binding != null && binding.operation() != null
                && (operationCode == null || operationCode.isBlank())) {
            operationCode = binding.operation();
        }
        if (operationCode == null || operationCode.isBlank()) {
            operationCode = operationRegistry.defaultOperationForActivity(activityId);
        }
        return operationCode;
    }

    private static String stringVar(DelegateExecution execution, String name) {
        Object v = execution.getVariable(name);
        return v != null ? String.valueOf(v) : null;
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

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return "{}";
        }
    }

    private void addEvent(String paymentId, String type, String message) {
        eventRepository.save(PaymentEvent.builder()
                .paymentId(paymentId)
                .eventType(type)
                .message(message)
                .createdAt(Instant.now())
                .build());
    }
}
