package co.vidacruz.asistente.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

class ApiExceptionHandlerTest {

    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    @Test
    void redisCaidoOConTimeoutResponde503ConRetryAfter() {
        Stream.<Exception>of(
                new RedisConnectionFailureException("conexion rechazada"),
                new QueryTimeoutException("Redis command timed out")).forEach(ex -> {
            var respuesta = handler.redisCaido(ex);
            assertThat(respuesta.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(respuesta.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("5");
        });
    }
}
