package co.vidacruz.asistente.infrastructure.config;

import co.vidacruz.asistente.application.LlmGateway;
import co.vidacruz.asistente.application.LlmResilience;
import co.vidacruz.asistente.application.ProtocoloRetriever;
import co.vidacruz.asistente.application.RagService;
import co.vidacruz.asistente.application.VistaUrgenciasRepository;
import co.vidacruz.asistente.application.VistaUrgenciasService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Hooks;

@Configuration
@EnableConfigurationProperties(AsistenteProperties.class)
public class AppConfig {

    static {
        Hooks.enableAutomaticContextPropagation();
    }

    @Bean
    CircuitBreakerRegistry circuitBreakerRegistry(AsistenteProperties props, MeterRegistry meters) {
        AsistenteProperties.Llm c = props.llm();
        CircuitBreakerConfig cfg = CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(c.windowSize())
                .minimumNumberOfCalls(Math.max(2, c.windowSize() / 2))
                .failureRateThreshold(c.failureRateThreshold())
                .waitDurationInOpenState(c.openDuration())
                .permittedNumberOfCallsInHalfOpenState(c.halfOpenCalls())
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .build();
        CircuitBreakerRegistry registry = CircuitBreakerRegistry.of(cfg);
        TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(registry).bindTo(meters);
        return registry;
    }

    @Bean
    LlmResilience llmResilience(CircuitBreakerRegistry registry, AsistenteProperties props, MeterRegistry meters) {
        CircuitBreaker cb = registry.circuitBreaker("llm");
        TimeLimiter tl = TimeLimiter.of("llm", TimeLimiterConfig.custom()
                .timeoutDuration(props.llm().timeout()).cancelRunningFuture(true).build());
        return new LlmResilience(cb, tl, meters);
    }

    @Bean
    RagService ragService(ProtocoloRetriever retriever, LlmGateway llm, LlmResilience resilience, ObjectMapper mapper,
                          MeterRegistry meters) {
        return new RagService(retriever, llm, resilience, mapper, meters);
    }

    @Bean
    VistaUrgenciasService vistaUrgenciasService(VistaUrgenciasRepository repo, MeterRegistry meters) {
        return new VistaUrgenciasService(repo, meters);
    }
}
