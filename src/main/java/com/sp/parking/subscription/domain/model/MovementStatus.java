package com.sp.parking.subscription.domain.model;

public enum MovementStatus {
  /** Compra solicitada por el dueño, esperando que el super administrador confirme el pago. */
  PENDING,
  COMPLETED,
  /** Compra rechazada o cancelada: no se aplico. */
  REJECTED
}
