package com.petties.petties.controller;

import com.petties.petties.integration.sepay.dto.SePayWebhookPayload;
import com.petties.petties.service.SePayWebhookService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("SePayWebhookController - API key authentication")
class SePayWebhookControllerUnitTest {

    private static final String KEY = "test-webhook-key";

    @Mock
    private SePayWebhookService sePayWebhookService;

    private SePayWebhookPayload tx() {
        return SePayWebhookPayload.builder()
                .id(1L)
                .transferType("in")
                .content("SUB8A1B2C3D")
                .transferAmount(new java.math.BigDecimal("199000"))
                .build();
    }

    @Test
    @DisplayName("Valid Apikey header is processed")
    void acceptsValidKey() {
        SePayWebhookController controller = new SePayWebhookController(sePayWebhookService, KEY);
        when(sePayWebhookService.handle(any())).thenReturn(SePayWebhookService.Result.SUCCESS);

        ResponseEntity<String> res = controller.handleSePayWebhook("Apikey " + KEY, tx());

        assertEquals(HttpStatus.OK, res.getStatusCode());
        assertEquals("SUCCESS", res.getBody());
    }

    @Test
    @DisplayName("Missing, malformed or wrong key returns 401 and is not processed")
    void rejectsInvalidKeys() {
        SePayWebhookController controller = new SePayWebhookController(sePayWebhookService, KEY);

        assertEquals(HttpStatus.UNAUTHORIZED, controller.handleSePayWebhook(null, tx()).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, controller.handleSePayWebhook(KEY, tx()).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, controller.handleSePayWebhook("Bearer " + KEY, tx()).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, controller.handleSePayWebhook("Apikey wrong", tx()).getStatusCode());
        verifyNoInteractions(sePayWebhookService);
    }

    @Test
    @DisplayName("Rejects everything when no key is configured (fail closed)")
    void failsClosedWhenKeyNotConfigured() {
        SePayWebhookController controller = new SePayWebhookController(sePayWebhookService, "");

        assertEquals(HttpStatus.UNAUTHORIZED, controller.handleSePayWebhook("Apikey ", tx()).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, controller.handleSePayWebhook("Apikey anything", tx()).getStatusCode());
        verifyNoInteractions(sePayWebhookService);
    }
}
