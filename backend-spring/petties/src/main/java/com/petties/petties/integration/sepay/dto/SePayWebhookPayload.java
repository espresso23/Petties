package com.petties.petties.integration.sepay.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * Body of a SePay webhook call (camelCase JSON).
 *
 * Note: this differs from {@link SePayTransactionDto}, which maps the snake_case
 * transaction-list response of the SePay user API.
 * See https://developer.sepay.vn/en/sepay-webhooks/tich-hop-webhook
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class SePayWebhookPayload {

    /** SePay transaction id (unique per transaction) */
    private Long id;
    private String gateway;
    private String transactionDate;
    private String accountNumber;
    /** Payment code extracted by SePay (may be null) */
    private String code;
    /** Transfer content written by the payer */
    private String content;
    /** "in" for incoming money, "out" for outgoing */
    private String transferType;
    private BigDecimal transferAmount;
    private BigDecimal accumulated;
    private String subAccount;
    private String referenceCode;
    private String description;
}
