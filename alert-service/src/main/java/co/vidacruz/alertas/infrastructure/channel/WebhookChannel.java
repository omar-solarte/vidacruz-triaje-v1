package co.vidacruz.alertas.infrastructure.channel;

import co.vidacruz.alertas.application.AlertChannel;
import co.vidacruz.alertas.application.Alerta;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.reactor.circuitbreaker.operator.CircuitBreakerOperator;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

/**
 * POST JSON a un webhook de chat (Teams / Slack). Reintento exponencial + CircuitBreaker (ADR-006).
 * El cuerpo incluye "text" (lo entienden Slack y los workflows de Teams) y el objeto estructurado "alerta".
 */
public class WebhookChannel implements AlertChannel {

    private static final Logger log = LoggerFactory.getLogger(WebhookChannel.class);

    private final WebClient client;
    private final CircuitBreaker circuitBreaker;
    private final int reintentos;
    private final Duration backoff;

    public WebhookChannel(WebClient.Builder builder, String url, CircuitBreaker circuitBreaker, int reintentos, Duration backoff) {
        this.client = builder.baseUrl(url).build();
        this.circuitBreaker = circuitBreaker;
        this.reintentos = reintentos;
        this.backoff = backoff;
    }

    @Override
    public String nombre() {
        return "webhook";
    }

    @Override
    public Mono<Void> enviar(Alerta a) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("text", a.mensaje());
        Map<String, Object> estructurado = new LinkedHashMap<>();
        estructurado.put("alertaId", a.alertaId());
        estructurado.put("tipo", "paciente_escalado");
        estructurado.put("pacienteId", a.pacienteId());
        estructurado.put("nivel", a.nivel());
        estructurado.put("nivelNumero", a.nivelNumero());
        estructurado.put("slaMinutos", a.slaMinutos());
        estructurado.put("minutosEnEspera", a.minutosEnEspera());
        estructurado.put("ocurridoEn", a.ocurridoEn());
        body.put("alerta", estructurado);

        return client.post().contentType(MediaType.APPLICATION_JSON).bodyValue(body)
                .retrieve().toBodilessEntity()
                .retryWhen(Retry.backoff(reintentos, backoff)
                        .doBeforeRetry(s -> log.warn("Reintentando webhook (intento {}): {}", s.totalRetries() + 1, s.failure().toString())))
                .transformDeferred(CircuitBreakerOperator.of(circuitBreaker))
                .then();
    }
}
