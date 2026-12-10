package com.sp.parking.subscription.infraestructure.payment;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import static org.springframework.http.HttpStatus.BAD_GATEWAY;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

/**
 * Pasarela SP-Pagos (checkout externo). La URL y la API key salen de variables de entorno
 * (SP_PAGOS_BASE_URL, SP_PARQUEADEROS_API_KEY); la llave nunca llega al frontend.
 */
@Slf4j
@Component
public class SpPagosClient {
  private final RestClient restClient;
  private final ObjectMapper objectMapper;
  private final String apiKey;
  private final String returnUrl;

  public SpPagosClient(
    @Value("${sp-pagos.base-url:https://www.sp-sandbox.com}") String baseUrl,
    @Value("${sp-pagos.api-key:}") String apiKey,
    @Value("${sp-pagos.return-url:http://localhost:4200/pagos/resultado}") String returnUrl,
    ObjectMapper objectMapper
  ) {
    SimpleClientHttpRequestFactory timeouts = new SimpleClientHttpRequestFactory();
    timeouts.setConnectTimeout(5_000);
    timeouts.setReadTimeout(15_000);
    this.restClient = RestClient.builder().baseUrl(baseUrl.replaceAll("/+$", "")).requestFactory(timeouts).build();
    this.objectMapper = objectMapper;
    this.apiKey = apiKey == null ? "" : apiKey.trim();
    this.returnUrl = returnUrl;
  }

  public record Customer(String document, String documentType, String name, String email, String phone, String address, String city) {}
  public record CreateRequest(String reference, long amount, String description, String returnUrl, Customer customer) {}

  @JsonIgnoreProperties(ignoreUnknown = true)
  public record Checkout(String reference, String checkoutUrl, BigDecimal amount, String status, String expiresAt) {}

  @JsonIgnoreProperties(ignoreUnknown = true)
  public record CheckoutState(String reference, String status, String message, BigDecimal amount, String transactionId,
                              String paymentMethod, String lastAttemptStatus, String paidAt, String expiresAt) {}

  public String apiKey() {
    return apiKey;
  }

  public boolean isConfigured() {
    return !apiKey.isBlank();
  }

  /** POST /api/v1/checkout: crea el cobro y devuelve el enlace al que se envia al usuario. */
  public Checkout create(String reference, long amount, String description, Customer customer) {
    requireConfigured();
    JsonNode body = call(() -> restClient.post().uri("/api/v1/checkout")
      .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
      .contentType(MediaType.APPLICATION_JSON)
      .body(new CreateRequest(reference, amount, description, returnUrl, customer))
      .retrieve()
      .body(JsonNode.class), "crear el pago");
    Checkout checkout = data(body, Checkout.class);
    if (checkout.checkoutUrl() == null || checkout.checkoutUrl().isBlank()) {
      throw new ResponseStatusException(BAD_GATEWAY, "SP-Pagos no devolvió el enlace de pago; intenta de nuevo");
    }
    return checkout;
  }

  /** GET /api/v1/checkout/{reference}: estado oficial del cobro. */
  public CheckoutState status(String reference) {
    requireConfigured();
    JsonNode body = call(() -> restClient.get().uri("/api/v1/checkout/{reference}", reference)
      .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
      .retrieve()
      .body(JsonNode.class), "consultar el pago");
    return data(body, CheckoutState.class);
  }

  /** Lee "data" de un cuerpo {"success":true,"data":{...}} (webhook incluido). */
  public <T> T data(JsonNode body, Class<T> type) {
    JsonNode data = body == null ? null : body.path("data");
    if (data == null || data.isMissingNode() || data.isNull()) {
      throw new ResponseStatusException(BAD_GATEWAY, "Respuesta inesperada de SP-Pagos");
    }
    try {
      return objectMapper.treeToValue(data, type);
    } catch (Exception ex) {
      throw new ResponseStatusException(BAD_GATEWAY, "Respuesta inesperada de SP-Pagos");
    }
  }

  private void requireConfigured() {
    if (!isConfigured()) {
      throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Los pagos en línea no están configurados (falta SP_PARQUEADEROS_API_KEY)");
    }
  }

  private JsonNode call(java.util.function.Supplier<JsonNode> request, String action) {
    try {
      return request.get();
    } catch (RestClientResponseException ex) {
      String detail = remoteMessage(ex.getResponseBodyAsString());
      log.warn("SP-Pagos respondio {} al {}: {}", ex.getStatusCode().value(), action, detail);
      throw new ResponseStatusException(BAD_GATEWAY, "SP-Pagos no pudo " + action + (detail == null ? "" : ": " + detail));
    } catch (RestClientException ex) {
      log.warn("No se pudo contactar SP-Pagos para {}: {}", action, ex.getMessage());
      throw new ResponseStatusException(SERVICE_UNAVAILABLE, "No se pudo contactar a SP-Pagos; intenta de nuevo en un momento");
    }
  }

  /** Mensaje legible del error de SP-Pagos ("message", "error" o el primer detalle de validacion). */
  private String remoteMessage(String body) {
    if (body == null || body.isBlank()) return null;
    try {
      JsonNode node = objectMapper.readTree(body);
      for (String field : new String[] {"message", "error", "detail"}) {
        JsonNode value = node.path(field);
        if (value.isTextual() && !value.asText().isBlank()) return value.asText();
      }
      JsonNode errors = node.path("errors");
      if (errors.isArray() && !errors.isEmpty()) return errors.get(0).isTextual() ? errors.get(0).asText() : errors.get(0).toString();
      if (errors.isObject() && errors.fields().hasNext()) return errors.fields().next().getValue().asText();
    } catch (Exception ignored) {
      // No era JSON.
    }
    return body.length() > 200 ? body.substring(0, 200) : body;
  }
}
