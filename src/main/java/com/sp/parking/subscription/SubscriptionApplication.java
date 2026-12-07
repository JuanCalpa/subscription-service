package com.sp.parking.subscription;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Suscripciones de SP Parqueaderos: planes por tiempo (3, 6 y 12 meses), recargas de entradas,
 * codigos de acceso o descuento, y la cuenta de cada parqueadero con su historial.
 */
@SpringBootApplication
public class SubscriptionApplication {
  public static void main(String[] args) {
    SpringApplication.run(SubscriptionApplication.class, args);
  }
}
