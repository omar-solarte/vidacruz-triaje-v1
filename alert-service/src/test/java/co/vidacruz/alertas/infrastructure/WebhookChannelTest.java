package co.vidacruz.alertas.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import co.vidacruz.alertas.application.Alerta;
import co.vidacruz.alertas.infrastructure.channel.WebhookChannel;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.test.StepVerifier;

class WebhookChannelTest {

    HttpServer server;
    AtomicInteger intentos = new AtomicInteger();
    volatile int fallosIniciales = 0;
    List<String> cuerpos = new CopyOnWriteArrayList<>();

    @BeforeEach
    void arrancar() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", ex -> {
            int n = intentos.incrementAndGet();
            cuerpos.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            ex.sendResponseHeaders(n <= fallosIniciales ? 503 : 200, -1);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void parar() {
        server.stop(0);
    }

    private WebhookChannel canal(CircuitBreaker cb) {
        return new WebhookChannel(WebClient.builder(), "http://127.0.0.1:" + server.getAddress().getPort() + "/hook",
                cb, 3, Duration.ofMillis(20));
    }

    private Alerta alerta() {
        return new Alerta(UUID.randomUUID(), UUID.randomUUID(), "CRITICO", 1, 5, 7.0, "ESCALAMIENTO - prueba",
                Instant.parse("2026-10-29T14:00:00Z"), "corr");
    }

    @Test
    void enviaCuerpoCompatibleConChatYReintentaConBackoff() {
        fallosIniciales = 2; // 503, 503, 200
        CircuitBreaker cb = CircuitBreaker.ofDefaults("t1");
        StepVerifier.create(canal(cb).enviar(alerta())).verifyComplete();
        assertThat(intentos.get()).isEqualTo(3);
        assertThat(cuerpos.get(2)).contains("\"text\":\"ESCALAMIENTO - prueba\"").contains("\"nivel\":\"CRITICO\"")
                .doesNotContain("nombre");
    }

    @Test
    void siAgotaReintentosFallaYElCircuitoSeAbreConSuficientesFallos() {
        fallosIniciales = Integer.MAX_VALUE;
        CircuitBreaker cb = CircuitBreaker.of("t2", CircuitBreakerConfig.custom().slidingWindowSize(4)
                .minimumNumberOfCalls(2).failureRateThreshold(50).waitDurationInOpenState(Duration.ofMinutes(1)).build());
        WebhookChannel canal = canal(cb);
        for (int i = 0; i < 3; i++) {
            StepVerifier.create(canal.enviar(alerta())).expectError().verify();
        }
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        int antes = intentos.get();
        StepVerifier.create(canal.enviar(alerta())).expectError().verify();
        assertThat(intentos.get()).as("con el circuito abierto no se golpea al webhook").isEqualTo(antes);
    }
}
