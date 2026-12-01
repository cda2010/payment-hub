package com.m2i.pti.service;

import com.excelis.ledger.api.LedgerServiceGrpc;
import com.excelis.ledger.api.TransferRequest;
import com.excelis.ledger.api.TransferResponse;
import com.google.protobuf.ByteString;
import com.m2i.pti.domain.Compte;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.ForwardingClientCall;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.StatusRuntimeException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.concurrent.TimeUnit;

@Service
public class LedgerEngineClient implements DisposableBean {

    private static final Metadata.Key<String> CLIENT = Metadata.Key.of("x-ledger-client", Metadata.ASCII_STRING_MARSHALLER);

    private final Logger log = LoggerFactory.getLogger(LedgerEngineClient.class);
    private final ManagedChannel channel;
    private final LedgerServiceGrpc.LedgerServiceBlockingStub stub;
    private final long deadlineMs;

    public LedgerEngineClient(
            @Value("${ledger.rust.target:127.0.0.1:8090}") String target,
            @Value("${ledger.rust.client:transaction-api}") String clientName,
            @Value("${ledger.rust.deadline-ms:8000}") long deadlineMs) {
        this.channel = ManagedChannelBuilder.forTarget(target).usePlaintext().build();
        this.stub = LedgerServiceGrpc.newBlockingStub(channel).withInterceptors(clientHeader(clientName));
        this.deadlineMs = deadlineMs;
    }

    public void transfer(Compte debit, Compte credit, BigDecimal montant, String reference) {
        transfer(accountId(debit), accountId(credit), montant, reference);
    }

    public void transfer(String source, String destination, BigDecimal montant, String reference) {
        if (source == null || destination == null || source.isBlank() || destination.isBlank()
                || source.indexOf(0) >= 0 || destination.indexOf(0) >= 0
                || source.length() > 64 || destination.length() > 64) {
            throw LedgerTransferException.rejected("compte illisible");
        }
        String amount = minor(montant);
        if (reference == null || reference.isBlank()) {
            throw LedgerTransferException.rejected("référence absente");
        }
        TransferRequest request = TransferRequest.newBuilder()
                .setSchemaVersion(1)
                .setTransactionId(reference)
                .setCommandId(reference)
                .setIdempotencyKey(reference)
                .setSourceAccountId(source)
                .setDestinationAccountId(destination)
                .setAmountMinor(amount)
                .setCurrency("XOF")
                .setBusinessReference(reference)
                .setCorrelationId(reference)
                .setIntegrity(ByteString.copyFrom(seal(source, destination, amount, reference, "XOF")))
                .build();
        TransferResponse response;
        try {
            response = stub.withDeadlineAfter(deadlineMs, TimeUnit.MILLISECONDS).transfer(request);
        } catch (StatusRuntimeException error) {
            log.warn("moteur injoignable pour {} : {}", reference, error.toString());
            throw LedgerTransferException.unknown("décision inconnue, renvoyez la même référence");
        }
        String status = response.getStatus();
        if ("COMMITTED".equals(status)) {
            return;
        }
        if ("REJECTED".equals(status)) {
            throw LedgerTransferException.rejected(french(response.getErrorCode(), response.getErrorMessage()));
        }
        throw LedgerTransferException.unknown("décision inconnue, renvoyez la même référence");
    }

    @Override
    public void destroy() {
        channel.shutdownNow();
    }

    static byte[] seal(String source, String destination, String amountMinor, String reference, String currency) {
        byte[][] parts = {
                source.getBytes(StandardCharsets.UTF_8),
                destination.getBytes(StandardCharsets.UTF_8),
                amountMinor.getBytes(StandardCharsets.UTF_8),
                (reference == null ? "" : reference).getBytes(StandardCharsets.UTF_8),
                currency.getBytes(StandardCharsets.UTF_8)
        };
        int size = 0;
        for (byte[] part : parts) {
            size += 4 + part.length;
        }
        byte[] preimage = new byte[size];
        int cursor = 0;
        for (byte[] part : parts) {
            preimage[cursor] = (byte) part.length;
            preimage[cursor + 1] = (byte) (part.length >>> 8);
            preimage[cursor + 2] = (byte) (part.length >>> 16);
            preimage[cursor + 3] = (byte) (part.length >>> 24);
            System.arraycopy(part, 0, preimage, cursor + 4, part.length);
            cursor += 4 + part.length;
        }
        try {
            return MessageDigest.getInstance("SHA-256").digest(preimage);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    static String accountId(Compte compte) {
        if (compte == null || compte.getCompteAutre() == null || compte.getCompteAutre().getCodeFse() == null || compte.getValeurCompte() == null) {
            throw LedgerTransferException.rejected("compte illisible");
        }
        String codeFse = compte.getCompteAutre().getCodeFse();
        String valeur = compte.getValeurCompte();
        if (codeFse.isBlank() || valeur.isBlank() || codeFse.indexOf(0) >= 0 || valeur.indexOf(0) >= 0) {
            throw LedgerTransferException.rejected("compte illisible");
        }
        String id = codeFse + ":" + valeur;
        if (id.length() > 64) {
            throw LedgerTransferException.rejected("compte illisible");
        }
        return id;
    }

    static String minor(BigDecimal montant) {
        if (montant == null) {
            throw LedgerTransferException.rejected("montant refusé");
        }
        BigDecimal stripped = montant.stripTrailingZeros();
        if (stripped.scale() > 0 || stripped.signum() <= 0) {
            throw LedgerTransferException.rejected("montant refusé");
        }
        String plain = stripped.toPlainString();
        if (plain.length() > 18 || plain.charAt(0) == '0') {
            throw LedgerTransferException.rejected("montant refusé");
        }
        return plain;
    }

    private static String french(String code, String message) {
        return switch (code) {
            case "INSUFFICIENT_FUNDS" -> "Solde insuffisant";
            case "ACCOUNT_NOT_FOUND" -> "Compte inexistant dans le moteur";
            case "IDEMPOTENCY_CONFLICT" -> "cette référence a déjà servi pour une autre opération";
            case "CURRENCY_MISMATCH" -> "devise refusée";
            default -> message == null || message.isBlank() ? "virement refusé" : message;
        };
    }

    private static ClientInterceptor clientHeader(String clientName) {
        return new ClientInterceptor() {
            @Override
            public <ReqT, RespT> ClientCall<ReqT, RespT> interceptCall(MethodDescriptor<ReqT, RespT> method, CallOptions callOptions, Channel next) {
                return new ForwardingClientCall.SimpleForwardingClientCall<>(next.newCall(method, callOptions)) {
                    @Override
                    public void start(Listener<RespT> responseListener, Metadata headers) {
                        headers.put(CLIENT, clientName);
                        super.start(responseListener, headers);
                    }
                };
            }
        };
    }
}
