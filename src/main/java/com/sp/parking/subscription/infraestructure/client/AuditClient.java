package com.sp.parking.subscription.infraestructure.client;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.RestClient;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Registra en la auditoria del parqueadero (reporting-audit-service) las recargas y movimientos del saldo.
 * Usa la entrada interna con AUDIT_INTERNAL_KEY porque varios eventos no tienen sesion de usuario
 * (pagos aprobados por el webhook de SP-Pagos, acciones del super administrador).
 * Se envia en segundo plano y despues del commit: un fallo de auditoria nunca bloquea ni revierte el pago.
 */
@Slf4j
@Component
public class AuditClient {
  public static final String RECHARGE_REQUEST = "RECHARGE_REQUEST";
  public static final String RECHARGE_APPROVED = "RECHARGE_APPROVED";
  public static final String RECHARGE_REJECTED = "RECHARGE_REJECTED";
  public static final String CODE_REDEEM = "CODE_REDEEM";
  public static final String BALANCE_ADJUST = "BALANCE_ADJUST";

  private static final ExecutorService SENDER = Executors.newSingleThreadExecutor(runnable -> {
    Thread thread = new Thread(runnable, "audit-sender");
    thread.setDaemon(true);
    return thread;
  });

  private final RestClient restClient;
  private final String internalKey;
  private final String source;

  public AuditClient(
    @Value("${services.audit.base-url:http://localhost:8085/api}") String baseUrl,
    @Value("${audit.internal-key:}") String internalKey,
    @Value("${spring.application.name}") String source
  ) {
    SimpleClientHttpRequestFactory timeouts = new SimpleClientHttpRequestFactory();
    timeouts.setConnectTimeout(3_000);
    timeouts.setReadTimeout(5_000);
    this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(timeouts).build();
    this.internalKey = internalKey == null ? "" : internalKey.trim();
    this.source = source;
  }

  public void record(UUID tenantId, UUID actorUuid, String actorName, String action, String entityRef, String details) {
    if (tenantId == null) return;
    if (internalKey.isBlank()) {
      log.debug("AUDIT_INTERNAL_KEY no configurada: no se audita {}", action);
      return;
    }
    Event event = new Event(tenantId, actorUuid, trim(actorName, 120), action, "SUBSCRIPTION", trim(entityRef, 120), trim(details, 1000), source);
    Runnable send = () -> SENDER.execute(() -> post(event));
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override public void afterCommit() { send.run(); }
      });
    } else {
      send.run();
    }
  }

  public static String money(BigDecimal amount) {
    NumberFormat format = NumberFormat.getIntegerInstance(Locale.forLanguageTag("es-CO"));
    return "$" + format.format(amount == null ? BigDecimal.ZERO : amount);
  }

  private void post(Event event) {
    try {
      restClient.post().uri("/audit/internal")
        .header("X-Internal-Key", internalKey)
        .contentType(MediaType.APPLICATION_JSON)
        .body(event)
        .retrieve()
        .toBodilessEntity();
    } catch (RuntimeException ex) {
      log.warn("No se pudo registrar la auditoría {} {}: {}", event.action(), event.entityRef(), ex.getMessage());
    }
  }

  private static String trim(String value, int max) {
    if (value == null) return null;
    String text = value.trim();
    return text.length() > max ? text.substring(0, max) : text;
  }

  record Event(UUID tenantId, UUID actorUuid, String actorName, String action, String entityType, String entityRef, String details, String source) {}
}
