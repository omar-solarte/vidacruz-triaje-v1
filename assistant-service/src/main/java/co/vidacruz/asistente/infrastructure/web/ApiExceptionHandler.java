package co.vidacruz.asistente.infrastructure.web;

import co.vidacruz.asistente.application.LlmNoDisponibleException;
import java.net.URI;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.support.WebExchangeBindException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebInputException;

@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    public record CampoInvalido(String campo, String mensaje) {
    }

    /** Modo degradado (ADR-005): 503 claro, sin contenido clinico. */
    @ExceptionHandler(LlmNoDisponibleException.class)
    public ResponseEntity<ProblemDetail> llmNoDisponible(LlmNoDisponibleException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage());
        pd.setTitle("Asistente clinico en modo degradado");
        pd.setType(URI.create("urn:vidacruz:error:llm-no-disponible"));
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, "30")
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(pd);
    }

    /** Redis caido: fallo de conexion (RedisConnectionFailureException es un DataAccessResourceFailureException) o timeout. */
    @ExceptionHandler({DataAccessResourceFailureException.class, QueryTimeoutException.class})
    public ResponseEntity<ProblemDetail> redisCaido(Exception ex) {
        log.error("Redis no disponible", ex);
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "La vista de urgencias no esta disponible temporalmente.");
        pd.setTitle("Vista de urgencias no disponible");
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "5")
                .contentType(MediaType.APPLICATION_PROBLEM_JSON).body(pd);
    }

    @ExceptionHandler(WebExchangeBindException.class)
    public ProblemDetail validacion(WebExchangeBindException ex) {
        List<CampoInvalido> errores = ex.getBindingResult().getFieldErrors().stream()
                .map(f -> new CampoInvalido(f.getField(), f.getDefaultMessage())).distinct().toList();
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                errores.isEmpty() ? "Solicitud invalida" : errores.get(0).mensaje());
        pd.setTitle("Datos de entrada invalidos");
        pd.setProperty("errores", errores);
        return pd;
    }

    @ExceptionHandler(ServerWebInputException.class)
    public ProblemDetail entradaMalformada(ServerWebInputException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Cuerpo de la solicitud mal formado");
        pd.setTitle("Solicitud mal formada");
        return pd;
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ProblemDetail estadoHttp(ResponseStatusException ex) {
        HttpStatus s = HttpStatus.resolve(ex.getStatusCode().value());
        ProblemDetail pd = ProblemDetail.forStatus(ex.getStatusCode());
        pd.setTitle(s == null ? "Error" : s.getReasonPhrase());
        return pd;
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail inesperado(Exception ex) {
        log.error("Error no controlado", ex);
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
                "Error interno. Consulte los logs con el traceId de la solicitud.");
        pd.setTitle("Error interno");
        return pd;
    }
}
