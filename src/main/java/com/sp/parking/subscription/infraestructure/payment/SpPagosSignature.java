package com.sp.parking.subscription.infraestructure.payment;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * Firma de los webhooks de SP-Pagos: X-SP-Pagos-Signature: sha256=<hex de HMAC-SHA256(cuerpo crudo, API key)>.
 * Se calcula sobre los bytes exactos recibidos (sin volver a serializar el JSON) y se compara en tiempo constante.
 */
public final class SpPagosSignature {
  private static final String PREFIX = "sha256=";

  private SpPagosSignature() {}

  public static String sign(byte[] rawBody, String apiKey) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(apiKey.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      return PREFIX + HexFormat.of().formatHex(mac.doFinal(rawBody));
    } catch (GeneralSecurityException ex) {
      throw new IllegalStateException("HMAC-SHA256 no disponible", ex);
    }
  }

  /** true solo si la firma corresponde al cuerpo y a la llave. Sin llave configurada nunca acepta. */
  public static boolean isValid(byte[] rawBody, String signatureHeader, String apiKey) {
    if (rawBody == null || signatureHeader == null || apiKey == null || apiKey.isBlank()) return false;
    String received = signatureHeader.trim();
    if (!received.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) return false;
    // El hex puede venir en mayusculas: se normaliza antes de comparar.
    String normalized = PREFIX + received.substring(PREFIX.length()).toLowerCase();
    return MessageDigest.isEqual(
      sign(rawBody, apiKey).getBytes(StandardCharsets.UTF_8),
      normalized.getBytes(StandardCharsets.UTF_8));
  }
}
