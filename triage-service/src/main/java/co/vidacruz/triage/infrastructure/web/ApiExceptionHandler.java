package co.vidacruz.triage.infrastructure.web;

import co.vidacruz.triage.domain.PacienteNoEncontradoException;
import co.vidacruz.triage.domain.TransicionInvalidaException;
import io.r2dbc.spi.R2dbcNonTransientResourceException;
import io.r2dbc.spi.R2dbcTransientResourceException;
import java.net.URI;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.support.WebExchangeBindException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebInputException;

/** Errores uniformes RFC 7807 (application/problem+json). Nunca expone trazas internas. */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    public record CampoInvalido(String campo, String mensaje) {
    }

    @ExceptionHandler(WebExchangeBindException.class)
    public ProblemDetail validacion(WebExchangeBindException ex) {
        List<CampoInvalido> errores = ex.getBindingResult().getFieldErrors().stream()
                .map(f -> new CampoInvalido(f.getField(), f.getDefaultMessage()))
                .distinct().toList();
        String detalle = errores.isEmpty() ? "Solicitud invalida" : errores.get(0).mensaje()
                + (errores.size() > 1 ? " (y " + (errores.size() - 1) + " error(es) mas)" : "");
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detalle);
        pd.setTitle("Datos de entrada invalidos");
        pd.setType(URI.create("urn:vidacruz:error:validacion"));
        pd.setProperty("errores", errores);
        return pd;
    }

    @ExceptionHandler(ServerWebInputException.class)
    public ProblemDetail entradaMalformada(ServerWebInputException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "Cuerpo o parametros mal formados: revise tipos, formato de fechas (ISO 8601) y valores del enum.");
        pd.setTitle("Solicitud mal formada");
        pd.setType(URI.create("urn:vidacruz:error:entrada-malformada"));
        return pd;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail argumentoInvalido(IllegalArgumentException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
        pd.setTitle("Parametro invalido");
        pd.setType(URI.create("urn:vidacruz:error:parametro-invalido"));
        return pd;
    }

    @ExceptionHandler(TransicionInvalidaException.class)
    public ProblemDetail transicion(TransicionInvalidaException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        pd.setTitle("Transicion de estado invalida");
        pd.setType(URI.create("urn:vidacruz:error:transicion-invalida"));
        return pd;
    }

    @ExceptionHandler(PacienteNoEncontradoException.class)
    public ProblemDetail noEncontrado(PacienteNoEncontradoException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        pd.setTitle("Paciente no encontrado");
        pd.setType(URI.create("urn:vidacruz:error:no-encontrado"));
        return pd;
    }

    /** Base de datos no disponible o saturada: 503 con Retry-After (el pod ya sale del balanceo por readiness). */
    @ExceptionHandler({CannotCreateTransactionException.class, DataAccessResourceFailureException.class,
            TransientDataAccessException.class, R2dbcTransientResourceException.class,
            R2dbcNonTransientResourceException.class})
    public ResponseEntity<ProblemDetail> baseDeDatosNoDisponible(Exception ex) {
        log.error("Base de datos no disponible", ex);
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "El registro no esta disponible temporalmente. Reintente en unos segundos.");
        pd.setTitle("Servicio temporalmente no disponible");
        pd.setType(URI.create("urn:vidacruz:error:base-de-datos-no-disponible"));
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "5")
                .contentType(MediaType.APPLICATION_PROBLEM_JSON).body(pd);
    }

    /** 404 de ruta, 405 de metodo, 406/415, etc.: se conserva el estado original. */
    @ExceptionHandler(ResponseStatusException.class)
    public ProblemDetail estadoHttp(ResponseStatusException ex) {
        HttpStatus status = HttpStatus.resolve(ex.getStatusCode().value());
        ProblemDetail pd = ProblemDetail.forStatus(ex.getStatusCode());
        pd.setTitle(status == null ? "Error" : status.getReasonPhrase());
        pd.setDetail(status != null && status.is4xxClientError() ? "Solicitud no soportada o recurso inexistente" : "Error");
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
