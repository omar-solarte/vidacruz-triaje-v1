package co.vidacruz.alertas.infrastructure.config;

import co.vidacruz.alertas.application.AlertChannel;
import co.vidacruz.alertas.application.AlertaDeduplicador;
import co.vidacruz.alertas.application.AlertaService;
import co.vidacruz.alertas.infrastructure.channel.WebhookChannel;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Hooks;

@Configuration
@EnableConfigurationProperties(AlertasProperties.class)
public class AppConfig {

    static {
        Hooks.enableAutomaticContextPropagation();
    }

    @Bean
    CircuitBreakerRegistry circuitBreakerRegistry(MeterRegistry meters) {
        CircuitBreakerRegistry registry = CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
                .slidingWindowSize(10).minimumNumberOfCalls(5).failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(30)).build());
        TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(registry).bindTo(meters);
        return registry;
    }

    /** Solo existe si hay URL configurada (ALERT_WEBHOOK_URL). */
    @Bean
    AlertChannel webhookChannel(AlertasProperties props, WebClient.Builder builder, CircuitBreakerRegistry registry) {
        String url = props.webhook().url();
        if (url == null || url.isBlank()) {
            return new NoopChannel();
        }
        return new WebhookChannel(builder, url, registry.circuitBreaker("webhook"), props.webhook().reintentos(),
                props.webhook().backoff());
    }

    @Bean
    AlertaService alertaService(List<AlertChannel> canales, AlertaDeduplicador dedupe, MeterRegistry meters) {
        return new AlertaService(canales.stream().filter(c -> !(c instanceof NoopChannel)).toList(), dedupe, meters);
    }

    /** Marcador para "webhook desactivado" (evita un bean opcional con null). */
    static final class NoopChannel implements AlertChannel {
        @Override
        public String nombre() {
            return "noop";
        }

        @Override
        public reactor.core.publisher.Mono<Void> enviar(co.vidacruz.alertas.application.Alerta alerta) {
            return reactor.core.publisher.Mono.empty();
        }
    }
}
