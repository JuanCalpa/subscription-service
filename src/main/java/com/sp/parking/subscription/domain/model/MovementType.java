package com.sp.parking.subscription.domain.model;

public enum MovementType {
  /** Entradas de bienvenida al crear la cuenta. */
  WELCOME,
  /** Compra de una recarga (pendiente hasta confirmar el pago). */
  RECHARGE,
  /** Codigo de entradas canjeado. */
  CODE_REDEMPTION,
  /** Entrada de vehiculo descontada del saldo. */
  ENTRY_CONSUMED,
  /** Venta o renovacion de una mensualidad descontada del saldo. */
  MONTHLY_CHARGE,
  ADMIN_ADJUSTMENT
}
