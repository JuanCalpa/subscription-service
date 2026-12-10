package com.sp.parking.subscription.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sp.parking.subscription.domain.model.MovementStatus;
import com.sp.parking.subscription.domain.model.MovementType;
import com.sp.parking.subscription.domain.model.SubscriptionMovement;
import com.sp.parking.subscription.domain.repository.SubscriptionAccountRepository;
import com.sp.parking.subscription.domain.repository.SubscriptionMovementRepository;
import com.sp.parking.subscription.infraestructure.payment.SpPagosClient;
import com.sp.parking.subscription.infraestructure.payment.SpPagosSignature;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class PaymentServiceTest {
  private static final String KEY = "sp_test_llave_de_prueba";
  private static final String REFERENCE = "SPP-11111111-2222-3333-4444-555555555555";

  private AccountService accountService;
  private SubscriptionMovementRepository movementRepository;
  private SpPagosClient client;
  private PaymentService service;
  private SubscriptionMovement movement;

  @BeforeEach
  void setUp() {
    accountService = mock(AccountService.class);
    movementRepository = mock(SubscriptionMovementRepository.class);
    client = mock(SpPagosClient.class);
    when(client.apiKey()).thenReturn(KEY);
    service = new PaymentService(accountService, movementRepository, mock(SubscriptionAccountRepository.class), client, new ObjectMapper());

    movement = SubscriptionMovement.builder()
      .uuid(UUID.randomUUID()).tenantId(UUID.randomUUID()).type(MovementType.RECHARGE).status(MovementStatus.PENDING)
      .description("Recarga 500").entriesDelta(500).amount(new BigDecimal("15000")).checkoutReference(REFERENCE).checkoutStatus("PENDING")
      .build();
    when(movementRepository.lockByCheckoutReference(REFERENCE)).thenReturn(Optional.of(movement));
    // Igual que AccountService real: aplicar marca el movimiento como COMPLETED y solo la primera vez devuelve true.
    when(accountService.applyPaid(any(), anyString())).thenAnswer(invocation -> {
      SubscriptionMovement target = invocation.getArgument(0);
      if (target.getStatus() == MovementStatus.COMPLETED) return false;
      target.setStatus(MovementStatus.COMPLETED);
      return true;
    });
  }

  @Test
  void approvedAplicaLaRecargaUnaSolaVezAunqueLleguenVariosAvisos() {
    service.applyState(REFERENCE, "APPROVED", new BigDecimal("15000"), "TX-1", "NEQUI");
    service.applyState(REFERENCE, "APPROVED", new BigDecimal("15000"), "TX-1", "NEQUI");
    service.applyState(REFERENCE, "approved", new BigDecimal("15000.00"), "TX-1", "NEQUI");

    verify(accountService, times(1)).applyPaid(movement, "TX-1");
    assertEquals(MovementStatus.COMPLETED, movement.getStatus());
    assertEquals("APPROVED", movement.getCheckoutStatus());
    assertEquals("NEQUI", movement.getPaymentMethod());
  }

  @Test
  void unRechazoDespuesDeAprobadoNoRevierteLaRecarga() {
    service.applyState(REFERENCE, "APPROVED", new BigDecimal("15000"), "TX-1", null);
    service.applyState(REFERENCE, "REJECTED", null, null, null);

    assertEquals(MovementStatus.COMPLETED, movement.getStatus());
    assertEquals("APPROVED", movement.getCheckoutStatus());
  }

  @Test
  void pendingYProcessingNoSumanEntradas() {
    service.applyState(REFERENCE, "PENDING", null, null, null);
    service.applyState(REFERENCE, "PROCESSING", null, null, "PSE");

    verify(accountService, never()).applyPaid(any(), anyString());
    assertEquals(MovementStatus.PENDING, movement.getStatus());
    assertEquals("PROCESSING", movement.getCheckoutStatus());
  }

  @Test
  void rejectedYExpiredDejanLaRecargaRechazadaSinSumar() {
    service.applyState(REFERENCE, "EXPIRED", null, null, null);

    verify(accountService, never()).applyPaid(any(), anyString());
    assertEquals(MovementStatus.REJECTED, movement.getStatus());
    assertTrue(movement.getDescription().contains("vencido"));
  }

  @Test
  void unApprovedTardioSobreUnaRecargaRechazadaIgualLaAplica() {
    service.applyState(REFERENCE, "REJECTED", null, null, null);
    service.applyState(REFERENCE, "APPROVED", new BigDecimal("15000"), "TX-2", null);

    verify(accountService, times(1)).applyPaid(movement, "TX-2");
    assertEquals(MovementStatus.COMPLETED, movement.getStatus());
  }

  @Test
  void approvedConMontoDistintoNoSumaYQuedaParaRevision() {
    service.applyState(REFERENCE, "APPROVED", new BigDecimal("100"), "TX-3", null);

    verify(accountService, never()).applyPaid(any(), anyString());
    assertEquals(MovementStatus.PENDING, movement.getStatus());
    assertTrue(movement.getDescription().contains("revisar"));
  }

  @Test
  void webhookConFirmaValidaAplicaYConFirmaInvalidaResponde401() {
    byte[] body = ("{\"event\":\"checkout.status_changed\",\"data\":{\"reference\":\"" + REFERENCE
      + "\",\"status\":\"APPROVED\",\"amount\":15000,\"transactionId\":\"TX-9\",\"paymentMethod\":\"CARD\"}}").getBytes(StandardCharsets.UTF_8);

    ResponseStatusException invalid = assertThrows(ResponseStatusException.class,
      () -> service.webhook(body, SpPagosSignature.sign(body, "otra_llave"), PaymentService.STATUS_CHANGED_EVENT));
    assertEquals(401, invalid.getStatusCode().value());
    verify(accountService, never()).applyPaid(any(), anyString());

    String signature = SpPagosSignature.sign(body, KEY);
    assertEquals(PaymentService.WebhookResult.PROCESSED, service.webhook(body, signature, PaymentService.STATUS_CHANGED_EVENT));
    // Reintento del mismo webhook: no suma otra vez.
    assertEquals(PaymentService.WebhookResult.PROCESSED, service.webhook(body, signature, PaymentService.STATUS_CHANGED_EVENT));
    verify(accountService, times(1)).applyPaid(movement, "TX-9");
  }

  @Test
  void webhookDeOtroEventoSeIgnoraYReferenciaDesconocidaNoFalla() {
    byte[] body = "{\"data\":{\"reference\":\"SPP-desconocida\",\"status\":\"APPROVED\"}}".getBytes(StandardCharsets.UTF_8);
    String signature = SpPagosSignature.sign(body, KEY);

    assertEquals(PaymentService.WebhookResult.IGNORED_EVENT, service.webhook(body, signature, "otro.evento"));
    when(movementRepository.lockByCheckoutReference("SPP-desconocida")).thenReturn(Optional.empty());
    assertEquals(PaymentService.WebhookResult.UNKNOWN_REFERENCE, service.webhook(body, signature, PaymentService.STATUS_CHANGED_EVENT));
  }
}
