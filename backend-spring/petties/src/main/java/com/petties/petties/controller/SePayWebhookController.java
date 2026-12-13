package com.petties.petties.controller;

import com.petties.petties.integration.sepay.dto.SePayWebhookPayload;
import com.petties.petties.service.SePayWebhookService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Webhook controller for SePay payment notifications.
 *
 * The endpoint is public (see SecurityConfig), so every request must carry the API key
 * configured in the SePay dashboard: {@code Authorization: Apikey <SEPAY_WEBHOOK_API_KEY>}.
 * Requests without a valid key are rejected with 401. If no key is configured the
 * webhook rejects everything (fail closed).
 */
@RestController
@RequestMapping("/webhooks/sepay")
@Slf4j
public class SePayWebhookController {

    private static final String APIKEY_PREFIX = "Apikey ";

    private final SePayWebhookService sePayWebhookService;
    private final String webhookApiKey;

    public SePayWebhookController(SePayWebhookService sePayWebhookService,
            @Value("${sepay.webhook-api-key:}") String webhookApiKey) {
        this.sePayWebhookService = sePayWebhookService;
        this.webhookApiKey = webhookApiKey;
    }

    @PostMapping
    public ResponseEntity<String> handleSePayWebhook(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody SePayWebhookPayload transaction) {

        if (!isAuthorized(authorization)) {
            log.warn("Rejected SePay webhook with missing/invalid API key (txId={})", transaction.getId());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Không có quyền truy cập");
        }

        log.info("Received SePay webhook: txId={}, type={}, amount={}, code={}, content='{}'",
                transaction.getId(), transaction.getTransferType(), transaction.getTransferAmount(),
                transaction.getCode(), transaction.getContent());

        SePayWebhookService.Result result = sePayWebhookService.handle(transaction);
        // Always 200 for authenticated requests so SePay does not keep retrying
        return ResponseEntity.ok(result.name());
    }

    boolean isAuthorized(String authorization) {
        if (webhookApiKey == null || webhookApiKey.isBlank()) {
            log.error("sepay.webhook-api-key is not configured; rejecting SePay webhook");
            return false;
        }
        if (authorization == null || !authorization.startsWith(APIKEY_PREFIX)) {
            return false;
        }
        byte[] provided = authorization.substring(APIKEY_PREFIX.length()).trim().getBytes(StandardCharsets.UTF_8);
        byte[] expected = webhookApiKey.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(provided, expected);
    }
}
