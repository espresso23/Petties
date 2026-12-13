package com.petties.petties.service;

import com.petties.petties.integration.sepay.dto.SePayWebhookPayload;
import com.petties.petties.model.Payment;
import com.petties.petties.model.UserSubscription;
import com.petties.petties.model.enums.PaymentStatus;
import com.petties.petties.model.enums.UserSubscriptionStatus;
import com.petties.petties.repository.PaymentRepository;
import com.petties.petties.repository.UserSubscriptionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Processes SePay bank-transfer webhooks.
 *
 * Authentication of the request is done in {@code SePayWebhookController}; this service only
 * handles the business rules:
 * - the payment is looked up and row-locked, so concurrent deliveries of the same webhook
 *   are processed once (a PAID payment is never processed again)
 * - the transferred amount must cover the payment amount
 * - payment + subscription changes run in one transaction
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SePayWebhookService {

    // Subscription payment code inside the transfer content (e.g. SUB8A1B2C3D)
    private static final Pattern SUB_PATTERN = Pattern.compile("SUB([A-Z0-9]{8})");

    private final PaymentRepository paymentRepository;
    private final UserSubscriptionRepository userSubscriptionRepository;
    private final NotificationService notificationService;

    public enum Result {
        NOT_INCOMING, NO_CONTENT, NO_MATCH, NOT_FOUND, ALREADY_PAID, AMOUNT_MISMATCH, SUCCESS
    }

    @Transactional
    public Result handle(SePayWebhookPayload transaction) {
        if (!"in".equalsIgnoreCase(transaction.getTransferType())) {
            return Result.NOT_INCOMING;
        }

        // SePay puts the detected payment code in "code"; fall back to the raw transfer content
        String content = ((transaction.getCode() != null ? transaction.getCode() : "") + " "
                + (transaction.getContent() != null ? transaction.getContent() : "")).trim();
        if (content.isEmpty()) {
            return Result.NO_CONTENT;
        }

        Matcher subMatcher = SUB_PATTERN.matcher(content.toUpperCase());
        if (subMatcher.find()) {
            return processSubscriptionPayment("SUB" + subMatcher.group(1), transaction);
        }

        log.info("No matching pattern found in SePay content: '{}'", content);
        return Result.NO_MATCH;
    }

    private Result processSubscriptionPayment(String subCode, SePayWebhookPayload tx) {
        log.info("Processing subscription payment for code: {} (sepayTxId={})", subCode, tx.getId());

        Optional<Payment> paymentOpt = paymentRepository.findByPaymentDescriptionForUpdate(subCode);
        if (paymentOpt.isEmpty()) {
            log.warn("No payment found matching description: {}", subCode);
            return Result.NOT_FOUND;
        }

        Payment payment = paymentOpt.get();
        if (payment.getStatus() == PaymentStatus.PAID) {
            log.info("Payment {} already marked as PAID, ignoring sepayTxId={}", payment.getPaymentId(), tx.getId());
            return Result.ALREADY_PAID;
        }

        BigDecimal received = tx.getTransferAmount();
        if (received == null || payment.getAmount() == null || received.compareTo(payment.getAmount()) < 0) {
            log.warn("Amount mismatch for payment {}: expected {}, received {} (sepayTxId={})",
                    payment.getPaymentId(), payment.getAmount(), received, tx.getId());
            return Result.AMOUNT_MISMATCH;
        }

        // 1. Mark payment as paid
        payment.markAsPaid();
        paymentRepository.save(payment);

        // 2. Activate linked subscription
        UserSubscription sub = payment.getSubscription();
        if (sub == null) {
            log.error("Payment {} is not linked to any subscription", payment.getPaymentId());
            return Result.SUCCESS;
        }

        sub.setStatus(UserSubscriptionStatus.ACTIVE);
        int durationDays = (sub.getPlan() != null) ? sub.getPlan().getDurationDays() : 30;
        LocalDateTime now = LocalDateTime.now();

        Optional<UserSubscription> currentActiveOpt = userSubscriptionRepository
                .findActiveSubscriptionByClinicId(sub.getClinic().getClinicId());

        if (currentActiveOpt.isPresent()
                && !currentActiveOpt.get().getSubscriptionId().equals(sub.getSubscriptionId())
                && currentActiveOpt.get().getEndDate() != null
                && currentActiveOpt.get().getEndDate().isAfter(now)) {
            // Cumulate: new subscription takes over the remaining time of the current one
            UserSubscription currentActive = currentActiveOpt.get();
            sub.setStartDate(now);
            sub.setEndDate(currentActive.getEndDate().plusDays(durationDays));
            currentActive.setStatus(UserSubscriptionStatus.EXPIRED);
            userSubscriptionRepository.save(currentActive);
            log.info("Cumulated subscription for clinic {}. Old EndDate: {}, New EndDate: {}",
                    sub.getClinic().getName(), currentActive.getEndDate(), sub.getEndDate());
        } else {
            sub.setStartDate(now);
            sub.setEndDate(now.plusDays(durationDays));
        }

        userSubscriptionRepository.save(sub);
        log.info("Subscription {} activated for clinic {}. End date: {}",
                sub.getSubscriptionId(), sub.getClinic().getName(), sub.getEndDate());

        // 3. Notify owner
        notificationService.sendSubscriptionSuccessNotification(sub);
        return Result.SUCCESS;
    }
}
