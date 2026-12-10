package com.sp.parking.subscription.infraestructure.payment;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class SpPagosSignatureTest {
  private static final String KEY = "sp_test_llave_de_prueba";
  private static final byte[] BODY = "{\"event\":\"checkout.status_changed\",\"data\":{\"reference\":\"SPP-1\",\"status\":\"APPROVED\",\"amount\":15000}}"
    .getBytes(StandardCharsets.UTF_8);

  @Test
  void calculaElHmacSha256ConocidoEnHexadecimal() {
    // Valor de referencia de RFC 4231 (caso 2): key "Jefe", data "what do ya want for nothing?".
    String signature = SpPagosSignature.sign("what do ya want for nothing?".getBytes(StandardCharsets.UTF_8), "Jefe");
    assertEquals("sha256=5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843", signature);
  }

  @Test
  void aceptaLaFirmaCorrecta() {
    assertTrue(SpPagosSignature.isValid(BODY, SpPagosSignature.sign(BODY, KEY), KEY));
  }

  @Test
  void aceptaHexEnMayusculasYEspacios() {
    String signature = SpPagosSignature.sign(BODY, KEY);
    String upper = "sha256=" + signature.substring(7).toUpperCase();
    assertTrue(SpPagosSignature.isValid(BODY, "  " + upper + " ", KEY));
  }

  @Test
  void rechazaUnCuerpoModificado() {
    String signature = SpPagosSignature.sign(BODY, KEY);
    byte[] tampered = new String(BODY, StandardCharsets.UTF_8).replace("15000", "1500").getBytes(StandardCharsets.UTF_8);
    assertFalse(SpPagosSignature.isValid(tampered, signature, KEY));
  }

  @Test
  void rechazaUnCambioDeEspaciosEnElJson() {
    // La firma es sobre los bytes exactos: re-serializar el JSON la invalida.
    String signature = SpPagosSignature.sign(BODY, KEY);
    byte[] reformatted = new String(BODY, StandardCharsets.UTF_8).replace(",", ", ").getBytes(StandardCharsets.UTF_8);
    assertFalse(SpPagosSignature.isValid(reformatted, signature, KEY));
  }

  @Test
  void rechazaOtraLlave() {
    assertFalse(SpPagosSignature.isValid(BODY, SpPagosSignature.sign(BODY, "otra_llave"), KEY));
  }

  @Test
  void rechazaEncabezadoAusenteSinPrefijoOLlaveVacia() {
    String signature = SpPagosSignature.sign(BODY, KEY);
    assertFalse(SpPagosSignature.isValid(BODY, null, KEY));
    assertFalse(SpPagosSignature.isValid(BODY, signature.substring(7), KEY));
    assertFalse(SpPagosSignature.isValid(BODY, "sha1=" + signature.substring(7), KEY));
    assertFalse(SpPagosSignature.isValid(BODY, signature, ""));
    assertFalse(SpPagosSignature.isValid(BODY, signature, null));
  }
}
