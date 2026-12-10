package com.sp.parking.subscription.web.dto;

import com.sp.parking.subscription.domain.model.CodeKind;
import com.sp.parking.subscription.domain.model.MovementStatus;
import com.sp.parking.subscription.domain.model.MovementType;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class SubscriptionDtos {
  private SubscriptionDtos() {}

  // ---------- Catalogo ----------

  public record RechargeResponse(UUID uuid, String name, String description, int entries, BigDecimal price, boolean active, int sortOrder) {}

  public record RechargeRequest(
    @NotBlank(message = "Ingresa el nombre de la recarga") @Size(max = 60) String name,
    @Size(max = 300) String description,
    @NotNull(message = "Ingresa la cantidad de entradas") @Min(value = 1, message = "La recarga debe incluir al menos 1 entrada") Integer entries,
    @NotNull(message = "Ingresa el precio") @DecimalMin(value = "0.0", message = "El precio no puede ser negativo") BigDecimal price,
    Boolean active,
    Integer sortOrder
  ) {}

  public record CodeResponse(UUID uuid, String code, String description, CodeKind kind, int value, Integer maxRedemptions,
                             int redemptions, LocalDate validUntil, boolean active, Instant createdAt) {}

  public record CodeRequest(
    @NotBlank(message = "Ingresa el código") @Size(min = 3, max = 40, message = "El código debe tener entre 3 y 40 caracteres") String code,
    @Size(max = 200) String description,
    @NotNull(message = "Elige el tipo de código") CodeKind kind,
    @NotNull(message = "Ingresa el valor del código") @Min(value = 1, message = "El valor debe ser mayor que cero") Integer value,
    @Min(value = 1, message = "Los usos máximos deben ser al menos 1") Integer maxRedemptions,
    LocalDate validUntil,
    Boolean active
  ) {}

  /** Valores del modelo de recargas que fija el super administrador. */
  public record SettingsResponse(int monthlyCostEntries, int welcomeEntries, int lowBalanceThreshold,
                                 Instant updatedAt, String updatedBy) {}

  public record SettingsRequest(
    @NotNull(message = "Ingresa cuántas entradas descuenta cada mes de mensualidad")
    @Min(value = 0, message = "El valor de la mensualidad no puede ser negativo") @Max(value = 100000, message = "Valor demasiado alto") Integer monthlyCostEntries,
    @NotNull(message = "Ingresa las entradas de bienvenida")
    @Min(value = 0, message = "Las entradas de bienvenida no pueden ser negativas") @Max(value = 100000, message = "Valor demasiado alto") Integer welcomeEntries,
    @NotNull(message = "Ingresa el aviso de saldo bajo")
    @Min(value = 0, message = "El aviso de saldo bajo no puede ser negativo") @Max(value = 100000, message = "Valor demasiado alto") Integer lowBalanceThreshold
  ) {}

  /** Lo que el parqueadero ve al recargar: recargas disponibles y cuanto cuesta una mensualidad. */
  public record CatalogResponse(List<RechargeResponse> recharges, int monthlyCostEntries) {}

  // ---------- Saldo del parqueadero ----------

  /**
   * Saldo del parqueadero.
   * - mode: ACTIVE (tiene entradas), EMPTY (sin saldo) o SUSPENDED.
   * - canRegisterEntries / canSellMonthly: si el saldo alcanza para una entrada / un mes de mensualidad.
   */
  public record StatusResponse(
    UUID tenantId,
    String mode,
    int entryCredits,
    long entriesUsed,
    long monthlyMonthsCharged,
    int monthlyCostEntries,
    int lowBalanceThreshold,
    boolean lowBalance,
    boolean suspended,
    boolean canRegisterEntries,
    boolean canSellMonthly,
    long pendingRequests
  ) {}

  public record MovementResponse(
    UUID uuid, UUID tenantId, MovementType type, MovementStatus status, String description, String itemName,
    String discountCode, Integer discountPercent, BigDecimal listPrice, BigDecimal amount,
    Integer entriesDelta, Integer monthlyMonths, Integer balanceAfter, String reference,
    String paymentReference, String requestedByName, String resolvedByName, Instant createdAt, Instant resolvedAt,
    String checkoutReference, String checkoutStatus, String checkoutUrl, Instant checkoutExpiresAt, String paymentMethod
  ) {}

  // ---------- Pagos en linea (SP-Pagos) ----------

  /** Datos del pagador con las mismas reglas que valida SP-Pagos. */
  public record BillingData(
    @NotBlank(message = "Elige el tipo de documento") @Pattern(regexp = "CC|CE|NIT|PP|TI", message = "Tipo de documento no válido") String documentType,
    @NotBlank(message = "Ingresa el número de documento")
    @Pattern(regexp = "^[A-Za-z0-9]{4,15}$", message = "El documento debe tener de 4 a 15 letras o números, sin puntos ni guiones (NIT sin dígito de verificación)")
    String document,
    @NotBlank(message = "Ingresa el nombre o razón social") @Size(min = 3, max = 200, message = "El nombre debe tener entre 3 y 200 caracteres") String name,
    @NotBlank(message = "Ingresa el correo") @Email(message = "El correo no es válido") @Size(max = 160) String email,
    @NotBlank(message = "Ingresa el celular") @Pattern(regexp = "^3[0-9]{9}$", message = "El celular debe tener 10 dígitos y empezar por 3") String phone,
    @NotBlank(message = "Ingresa la dirección") @Size(min = 5, max = 200, message = "La dirección debe tener entre 5 y 200 caracteres") String address,
    @NotBlank(message = "Ingresa la ciudad") @Size(min = 2, max = 100, message = "La ciudad no es válida") String city
  ) {}

  public record CheckoutRequest(
    @NotNull(message = "Elige la recarga") UUID rechargeUuid,
    @Size(max = 40) String discountCode,
    @NotNull(message = "Faltan los datos de facturación") @jakarta.validation.Valid BillingData customer
  ) {}

  /** checkoutUrl: a donde se envia al usuario. Si la recarga quedo en $0 (descuento total) ya se aplico y no hay pago. */
  public record CheckoutStartResponse(MovementResponse movement, String checkoutUrl, String reference, boolean applied) {}

  /** Estado oficial del cobro. status: PENDING, PROCESSING, APPROVED, REJECTED o EXPIRED. */
  public record PaymentStatusResponse(String reference, String status, String message, String paymentMethod, MovementResponse movement) {}

  /** Compra de una recarga (queda pendiente hasta que se confirme el pago). */
  public record PurchaseRequest(
    @NotNull(message = "Elige la recarga") UUID rechargeUuid,
    @Size(max = 40) String discountCode
  ) {}

  public record RedeemRequest(@NotBlank(message = "Ingresa el código") @Size(max = 40) String code) {}

  /** parking-operation-service al registrar la entrada de un vehiculo sin mensualidad. */
  public record ConsumeRequest(@Size(max = 80) String reference, @Size(max = 20) String plate) {}

  /** parking-operation-service al vender o renovar una mensualidad. */
  public record MonthlyChargeRequest(
    @NotNull(message = "Indica los meses de la mensualidad") @Min(value = 1, message = "La mensualidad es de al menos 1 mes") @Max(value = 120, message = "Máximo 120 meses") Integer months,
    @Size(max = 80) String reference,
    @Size(max = 20) String plate
  ) {}

  /** allowed=false cuando no alcanza el saldo o la cuenta esta suspendida: la operacion no se registra. */
  public record ConsumeResponse(boolean allowed, String mode, int entryCredits, int charged, String message) {}

  // ---------- Super administrador ----------

  /** Confirmar el pago (con su referencia) o rechazar una recarga pendiente. */

  /** Ajuste manual de una cuenta: saldo, suspension y notas. Los campos null no se cambian. */
  public record AccountUpdateRequest(@Min(value = 0, message = "El saldo no puede ser negativo") Integer entryCredits,
                                     Boolean suspended, @Size(max = 300) String adminNotes) {}

  /** Asignar una recarga sin pago (cortesia, convenio, pago por fuera...). */
  public record GrantRequest(@NotNull(message = "Elige la recarga") UUID rechargeUuid, @Size(max = 200) String note) {}

  public record AccountResponse(UUID tenantId, String mode, int entryCredits, long entriesUsed, long monthlyMonthsCharged,
                                boolean lowBalance, boolean suspended, String adminNotes, long pendingRequests,
                                Instant createdAt, Instant updatedAt) {}
}
