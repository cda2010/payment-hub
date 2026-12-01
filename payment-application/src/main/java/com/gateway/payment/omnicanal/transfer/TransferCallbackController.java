package com.gateway.payment.omnicanal.transfer;

import com.gateway.payment.bpm.ReadyTransferCoordinator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Rappel d'omnicanal. Le jeton est comparé avant toute écriture.
 */
@RestController
@RequestMapping("/api/v1/internal/omnicanal")
public class TransferCallbackController {

    private final TransferCallbackService callbacks;
    private final ReadyTransferCoordinator readyTransfer;
    private final String token;

    public TransferCallbackController(
            TransferCallbackService callbacks,
            ReadyTransferCoordinator readyTransfer,
            @Value("${gateway.transfer.callback-token}") String token
    ) {
        this.callbacks = callbacks;
        this.readyTransfer = readyTransfer;
        this.token = token;
    }

    @PostMapping("/transfer-result")
    public ResponseEntity<Void> result(
            @RequestHeader(value = "X-Transfer-Callback-Token", required = false) String presented,
            @RequestBody TransferResult body
    ) {
        if (!StringUtils.hasText(token) || !token.equals(presented)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (body == null || !StringUtils.hasText(body.paymentId())) {
            return ResponseEntity.badRequest().build();
        }
        callbacks.apply(body.paymentId(), body.success(), body.codeErr(), body.message(), body.providerReference());
        if (body.success()) {
            readyTransfer.wake(body.paymentId());
        }
        return ResponseEntity.ok().build();
    }

    public record TransferResult(
            String paymentId,
            boolean success,
            String codeErr,
            String message,
            String providerReference
    ) {
    }
}
