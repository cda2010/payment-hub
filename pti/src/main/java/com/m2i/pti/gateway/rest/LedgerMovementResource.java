package com.m2i.pti.gateway.rest;

import com.m2i.pti.service.LedgerProjectionService;
import com.m2i.pti.service.dto.LedgerMovementEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

@RestController
@RequestMapping("/api/gateway")
public class LedgerMovementResource {

    private final Logger log = LoggerFactory.getLogger(LedgerMovementResource.class);
    private final LedgerProjectionService projection;
    private final Executor projectionExecutor;
    private final String token;

    public LedgerMovementResource(LedgerProjectionService projection, @Qualifier("ledgerProjectionExecutor") Executor projectionExecutor, @Value("${ledger.event.token:ledger-event}") String token) {
        this.projection = projection;
        this.projectionExecutor = projectionExecutor;
        this.token = token;
    }

    @PostMapping("/ledger-mouvements")
    public ResponseEntity<Void> apply(@RequestHeader(value = "X-Ledger-Event", required = false) String header, @RequestBody LedgerMovementEvent event) {
        if (header == null || !header.equals(token)) {
            return ResponseEntity.status(401).build();
        }
        try {
            projectionExecutor.execute(() -> appliquer(event));
        } catch (RejectedExecutionException rejected) {
            return ResponseEntity.status(503).build();
        }
        return ResponseEntity.noContent().build();
    }

    private void appliquer(LedgerMovementEvent event) {
        try {
            projection.apply(event);
        } catch (RuntimeException error) {
            log.warn("projection du mouvement {} : {}", event == null ? null : event.getCommitIndex(), error.toString());
        }
    }
}
