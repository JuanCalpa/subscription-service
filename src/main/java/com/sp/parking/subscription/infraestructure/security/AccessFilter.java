package com.sp.parking.subscription.infraestructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.server.ResponseStatusException;
import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.FORBIDDEN;

/**
 * Toda la API exige una sesion valida.
 * - /api/admin/**: solo super administradores de la plataforma (sin X-Tenant-Id).
 * - El resto: el usuario debe pertenecer al parqueadero de X-Tenant-Id.
 * Deja el usuario, su nombre y su rol como atributos de la peticion.
 */
@Component
@RequiredArgsConstructor
public class AccessFilter extends OncePerRequestFilter {
  public static final String TENANT_HEADER = "X-Tenant-Id";
  public static final String USER_ATTRIBUTE = "auth.userUuid";
  public static final String USER_NAME_ATTRIBUTE = "auth.userName";
  public static final String ROLE_ATTRIBUTE = "auth.role";

  private final SessionClient sessionClient;
  private final ObjectMapper objectMapper;

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    // El webhook de SP-Pagos no trae sesion: lo valida la firma HMAC en PaymentService.
    return !request.getRequestURI().startsWith("/api/") || HttpMethod.OPTIONS.matches(request.getMethod())
      || "/api/payments/sp-pagos/webhook".equals(request.getRequestURI());
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
    throws ServletException, IOException {
    try {
      SessionClient.Session session = sessionClient.validate(request.getHeader(HttpHeaders.AUTHORIZATION));
      if (request.getRequestURI().startsWith("/api/admin/")) {
        if (!session.user().platformAdmin()) throw new ResponseStatusException(FORBIDDEN, "Solo el super administrador de la plataforma puede hacer esto");
        request.setAttribute(ROLE_ATTRIBUTE, "PLATFORM_ADMIN");
      } else {
        UUID tenantId = tenantId(request);
        String role = session.roleIn(tenantId)
          .orElseThrow(() -> new ResponseStatusException(FORBIDDEN, "No tienes acceso a este parqueadero"));
        request.setAttribute(ROLE_ATTRIBUTE, role);
      }
      request.setAttribute(USER_ATTRIBUTE, session.user().uuid());
      request.setAttribute(USER_NAME_ATTRIBUTE, session.user().fullName());
    } catch (ResponseStatusException ex) {
      reject(response, ex);
      return;
    }
    chain.doFilter(request, response);
  }

  private UUID tenantId(HttpServletRequest request) {
    String value = request.getHeader(TENANT_HEADER);
    if (value == null || value.isBlank()) throw new ResponseStatusException(BAD_REQUEST, "Falta el encabezado " + TENANT_HEADER);
    try {
      return UUID.fromString(value.trim());
    } catch (IllegalArgumentException ex) {
      throw new ResponseStatusException(BAD_REQUEST, "El encabezado " + TENANT_HEADER + " no es válido");
    }
  }

  private void reject(HttpServletResponse response, ResponseStatusException ex) throws IOException {
    HttpStatus status = HttpStatus.valueOf(ex.getStatusCode().value());
    response.setStatus(status.value());
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    response.setCharacterEncoding("UTF-8");
    objectMapper.writeValue(response.getWriter(), Map.of(
      "timestamp", Instant.now().toString(),
      "status", status.value(),
      "error", status.getReasonPhrase(),
      "message", ex.getReason() == null ? status.getReasonPhrase() : ex.getReason()
    ));
  }
}
