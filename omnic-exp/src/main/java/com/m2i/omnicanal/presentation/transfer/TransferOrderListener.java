package com.m2i.omnicanal.presentation.transfer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Consomme l'ordre, exécute la présentation existante, puis rappelle payment-2.
 * Une erreur technique ne confirme pas un rejet : le message sera repris.
 */
public class TransferOrderListener {

    private static final Logger log = LoggerFactory.getLogger(TransferOrderListener.class);

    private final ObjectMapper json;
    private final RestClient http;
    private final String callbackUrl;
    private final String callbackToken;
    private final String presentationUrl;

    public TransferOrderListener(
            ObjectMapper json,
            @Value("${omnicanal.transfer.callback-url:http://127.0.0.1:8080/api/v1/internal/omnicanal/transfer-result}") String callbackUrl,
            @Value("${omnicanal.transfer.callback-token:dev-transfer-callback}") String callbackToken,
            @Value("${server.port:5981}") int port
    ) {
        this.json = json;
        this.callbackUrl = callbackUrl;
        this.callbackToken = callbackToken;
        this.presentationUrl = "http://127.0.0.1:" + port + "/api/omnicanalPresentation";
        this.http = RestClient.builder().build();
    }

    @KafkaListener(topics = "payment.omnicanal.transfer", groupId = "omnicanal-transfer", concurrency = "4")
    public void onOrder(String payload) throws Exception {
        JsonNode root = json.readTree(payload);
        String paymentId = text(root, "paymentId");
        JsonNode request = root.get("request");
        if (paymentId == null || request == null || request.isNull()) {
            log.warn("ordre de virement illisible");
            return;
        }
        String body;
        try {
            body = http.post()
                    .uri(presentationUrl)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(request))
                    .retrieve()
                    .body(String.class);
        } catch (RuntimeException ex) {
            log.warn("présentation {} non exécutée : {}", paymentId, ex.toString());
            throw ex;
        }
        JsonNode result = body == null || body.isBlank() ? json.createObjectNode() : json.readTree(body);
        String code = firstText(result, "codeErr", "errCode");
        String message = firstText(result, "msg", "message");
        if (code == null) {
            throw new IllegalStateException("réponse omnicanal sans code pour " + paymentId);
        }
        boolean success = "0".equals(code) || "00".equals(code);
        Map<String, Object> callback = new LinkedHashMap<>();
        callback.put("paymentId", paymentId);
        callback.put("success", success);
        callback.put("codeErr", code);
        callback.put("message", message);
        callback.put("providerReference", paymentId);
        http.post()
                .uri(callbackUrl)
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Transfer-Callback-Token", callbackToken)
                .body(json.writeValueAsString(callback))
                .retrieve()
                .toBodilessEntity();
        if (!success) {
            log.info("virement {} refusé code={}", paymentId, code);
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        String raw = value.asText();
        return raw == null || raw.isBlank() ? null : raw;
    }

    private String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = text(node, field);
            if (value != null) {
                return value;
            }
            JsonNode nested = node.get("responseEntity");
            if (nested != null) {
                value = text(nested, field);
                if (value != null) {
                    return value;
                }
            }
        }
        return null;
    }
}
