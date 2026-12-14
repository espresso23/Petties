package com.petties.petties.service;

import com.petties.petties.integration.sepay.dto.SePayWebhookPayload;
import com.petties.petties.model.Clinic;
import com.petties.petties.model.Payment;
import com.petties.petties.model.SubscriptionPlan;
import com.petties.petties.model.UserSubscription;
import com.petties.petties.model.enums.PaymentStatus;
import com.petties.petties.model.enums.UserSubscriptionStatus;
import com.petties.petties.repository.PaymentRepository;
import com.petties.petties.repository.UserSubscriptionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("SePayWebhookService")
class SePayWebhookServiceUnitTest {

    private static final String SUB_CODE = "SUB8A1B2C3D";

    @Mock
    private PaymentRepository paymentRepository;
    @Mock
    private UserSubscriptionRepository userSubscriptionRepository;
    @Mock
    private NotificationService notificationService;

    @InjectMocks
    private SePayWebhookService service;

    private Payment payment;
    private UserSubscription subscription;
    private Clinic clinic;

    @BeforeEach
    void setUp() {
        clinic = new Clinic();
        clinic.setClinicId(UUID.randomUUID());
        clinic.setName("Clinic A");

        SubscriptionPlan plan = new SubscriptionPlan();
        plan.setDurationDays(30);

        subscription = new UserSubscription();
        subscription.setSubscriptionId(UUID.randomUUID());
        subscription.setClinic(clinic);
        subscription.setPlan(plan);
        subscription.setStatus(UserSubscriptionStatus.PENDING_PAYMENT);

        payment = new Payment();
        payment.setPaymentId(UUID.randomUUID());
        payment.setAmount(new BigDecimal("199000.00"));
        payment.setPaymentDescription(SUB_CODE);
        payment.setStatus(PaymentStatus.PENDING);
        payment.setSubscription(subscription);
    }

    private SePayWebhookPayload tx(String content, String amount) {
        return SePayWebhookPayload.builder()
                .id(92704L)
                .transferType("in")
                .content(content)
                .transferAmount(amount == null ? null : new java.math.BigDecimal(amount))
                .build();
    }

    @Test
    @DisplayName("Activates subscription when amount is enough")
    void activatesSubscriptionWhenAmountEnough() {
        when(paymentRepository.findByPaymentDescriptionForUpdate(SUB_CODE)).thenReturn(Optional.of(payment));
        when(userSubscriptionRepository.findActiveSubscriptionByClinicId(clinic.getClinicId())).thenReturn(Optional.empty());

        SePayWebhookService.Result result = service.handle(tx("CK " + SUB_CODE.toLowerCase() + " thanh toan", "199000"));

        assertEquals(SePayWebhookService.Result.SUCCESS, result);
        assertEquals(PaymentStatus.PAID, payment.getStatus());
        assertEquals(UserSubscriptionStatus.ACTIVE, subscription.getStatus());
        assertNotNull(subscription.getEndDate());
        verify(notificationService).sendSubscriptionSuccessNotification(subscription);
    }

    @Test
    @DisplayName("Does not activate when transferred amount is lower than payment amount")
    void rejectsUnderpayment() {
        when(paymentRepository.findByPaymentDescriptionForUpdate(SUB_CODE)).thenReturn(Optional.of(payment));

        SePayWebhookService.Result result = service.handle(tx(SUB_CODE, "1000"));

        assertEquals(SePayWebhookService.Result.AMOUNT_MISMATCH, result);
        assertEquals(PaymentStatus.PENDING, payment.getStatus());
        verify(paymentRepository, never()).save(any());
        verify(userSubscriptionRepository, never()).save(any());
        verifyNoInteractions(notificationService);
    }

    @Test
    @DisplayName("Does not activate when amount is missing")
    void rejectsMissingAmount() {
        when(paymentRepository.findByPaymentDescriptionForUpdate(SUB_CODE)).thenReturn(Optional.of(payment));

        assertEquals(SePayWebhookService.Result.AMOUNT_MISMATCH, service.handle(tx(SUB_CODE, null)));
        assertEquals(PaymentStatus.PENDING, payment.getStatus());
    }

    @Test
    @DisplayName("Ignores outgoing transfers")
    void ignoresOutgoingTransfers() {
        SePayWebhookPayload out = tx(SUB_CODE, "199000");
        out.setTransferType("out");

        assertEquals(SePayWebhookService.Result.NOT_INCOMING, service.handle(out));
        verifyNoInteractions(paymentRepository, userSubscriptionRepository, notificationService);
    }

    @Test
    @DisplayName("Uses the payment code detected by SePay")
    void usesSePayCodeField() {
        when(paymentRepository.findByPaymentDescriptionForUpdate(SUB_CODE)).thenReturn(Optional.of(payment));
        when(userSubscriptionRepository.findActiveSubscriptionByClinicId(clinic.getClinicId())).thenReturn(Optional.empty());
        SePayWebhookPayload payload = tx("NGUYEN VAN A chuyen tien", "199000");
        payload.setCode(SUB_CODE);

        assertEquals(SePayWebhookService.Result.SUCCESS, service.handle(payload));
    }

    @Test
    @DisplayName("Duplicate webhook for an already paid payment is ignored")
    void ignoresAlreadyPaid() {
        payment.markAsPaid();
        when(paymentRepository.findByPaymentDescriptionForUpdate(SUB_CODE)).thenReturn(Optional.of(payment));

        SePayWebhookService.Result result = service.handle(tx(SUB_CODE, "199000"));

        assertEquals(SePayWebhookService.Result.ALREADY_PAID, result);
        verify(paymentRepository, never()).save(any());
        verifyNoInteractions(userSubscriptionRepository, notificationService);
    }

    @Test
    @DisplayName("Extends from the end of the current active subscription")
    void cumulatesWithActiveSubscription() {
        UserSubscription current = new UserSubscription();
        current.setSubscriptionId(UUID.randomUUID());
        current.setStatus(UserSubscriptionStatus.ACTIVE);
        LocalDateTime currentEnd = LocalDateTime.now().plusDays(10);
        current.setEndDate(currentEnd);

        when(paymentRepository.findByPaymentDescriptionForUpdate(SUB_CODE)).thenReturn(Optional.of(payment));
        when(userSubscriptionRepository.findActiveSubscriptionByClinicId(clinic.getClinicId())).thenReturn(Optional.of(current));

        assertEquals(SePayWebhookService.Result.SUCCESS, service.handle(tx(SUB_CODE, "199000.00")));
        assertEquals(currentEnd.plusDays(30), subscription.getEndDate());
        assertEquals(UserSubscriptionStatus.EXPIRED, current.getStatus());
    }

    @Test
    @DisplayName("Returns NOT_FOUND / NO_MATCH / NO_CONTENT without side effects")
    void noSideEffectsForUnknownTransfers() {
        when(paymentRepository.findByPaymentDescriptionForUpdate(SUB_CODE)).thenReturn(Optional.empty());

        assertEquals(SePayWebhookService.Result.NOT_FOUND, service.handle(tx(SUB_CODE, "199000")));
        assertEquals(SePayWebhookService.Result.NO_MATCH, service.handle(tx("chuyen tien an trua", "50000")));
        assertEquals(SePayWebhookService.Result.NO_CONTENT, service.handle(tx(null, "50000")));
        verify(paymentRepository, never()).save(any());
    }
}
