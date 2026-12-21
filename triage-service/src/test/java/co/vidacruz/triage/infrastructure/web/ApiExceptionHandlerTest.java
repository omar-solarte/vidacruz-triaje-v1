package co.vidacruz.triage.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.CannotCreateTransactionException;

class ApiExceptionHandlerTest {

    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    @Test
    void baseDeDatosCaidaResponde503ConRetryAfterSinFiltrarDetalle() {
        Stream.<Exception>of(
                new CannotCreateTransactionException("host interno db:5432"),
                new DataAccessResourceFailureException("host interno db:5432"),
                new QueryTimeoutException("host interno db:5432")).forEach(ex -> {
            var respuesta = handler.baseDeDatosNoDisponible(ex);
            assertThat(respuesta.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(respuesta.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("5");
            assertThat(respuesta.getBody().getDetail()).doesNotContain("db:5432");
        });
    }
}
