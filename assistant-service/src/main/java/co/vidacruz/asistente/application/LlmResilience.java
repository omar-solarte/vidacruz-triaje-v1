package co.vidacruz.asistente.application;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.reactor.circuitbreaker.operator.CircuitBreakerOperator;
import io.github.resilience4j.reactor.timelimiter.TimeLimiterOperator;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

/**
 * Proteccion unica para TODA llamada remota al proveedor de IA (embeddings y chat): TimeLimiter dentro de
 * CircuitBreaker, metrica de latencia y traduccion a LlmNoDisponibleException (ADR-005).
 * Solo errores de infraestructura llegan aqui; los resultados de dominio ("sin protocolo") no pasan por el circuito.
 */
public class LlmResilience {

    private static final Logger log = LoggerFactory.getLogger(LlmResilience.class);
    static final String MENSAJE = "El asistente clinico esta en modo degradado: el proveedor de IA no esta disponible. "
            + "Consulte los protocolos impresos o reintente en unos instantes.";

    private final CircuitBreaker circuitBreaker;
    private final TimeLimiter timeLimiter;
    private final MeterRegistry registry;

    public LlmResilience(CircuitBreaker circuitBreaker, TimeLimiter timeLimiter, MeterRegistry registry) {
        this.circuitBreaker = circuitBreaker;
        this.timeLimiter = timeLimiter;
        this.registry = registry;
    }

    public <T> Mono<T> proteger(String operacion, Mono<T> llamada) {
        return Mono.defer(() -> {
            Timer.Sample muestra = Timer.start(registry);
            return llamada
                    .transformDeferred(TimeLimiterOperator.of(timeLimiter))
                    .transformDeferred(CircuitBreakerOperator.of(circuitBreaker))
                    .doOnSuccess(v -> muestra.stop(timer(operacion, "ok")))
                    .doOnError(e -> muestra.stop(timer(operacion, resultado(e))))
                    .onErrorMap(e -> !(e instanceof LlmNoDisponibleException), e -> {
                        if (e instanceof CallNotPermittedException) {
                            log.warn("Circuito del LLM abierto: se responde en modo degradado ({})", operacion);
                        } else {
                            log.error("Fallo del proveedor de IA en '{}': {}", operacion, e.toString());
                        }
                        return new LlmNoDisponibleException(MENSAJE, e);
                    });
        });
    }

    private Timer timer(String operacion, String resultado) {
        return Timer.builder("asistente.llm.latencia")
                .description("Latencia de llamadas al proveedor LLM")
                .tag("operacion", operacion).tag("resultado", resultado)
                .publishPercentileHistogram().register(registry);
    }

    private static String resultado(Throwable e) {
        if (e instanceof CallNotPermittedException) {
            return "circuito_abierto";
        }
        if (e instanceof TimeoutException) {
            return "timeout";
        }
        return "error";
    }
}
