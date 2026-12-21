package co.vidacruz.triage.infrastructure.config;

import co.vidacruz.triage.application.AuditoriaRepository;
import co.vidacruz.triage.application.CorrelacionProvider;
import co.vidacruz.triage.application.OutboxRepository;
import co.vidacruz.triage.application.PacienteRepository;
import co.vidacruz.triage.application.ReporteRepository;
import co.vidacruz.triage.application.ReporteService;
import co.vidacruz.triage.application.TriageService;
import co.vidacruz.triage.domain.ClasificadorTriage;
import co.vidacruz.triage.domain.PoliticaSla;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import java.time.Clock;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.ReactiveTransactionManager;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Hooks;

@Configuration
@EnableConfigurationProperties(TriageProperties.class)
public class AppConfig {

    static {
        // Propaga el contexto de traza (traceId en logs) a traves de los operadores reactivos
        Hooks.enableAutomaticContextPropagation();
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    ClasificadorTriage clasificadorTriage() {
        return new ClasificadorTriage();
    }

    @Bean
    PoliticaSla politicaSla(TriageProperties props) {
        return new PoliticaSla(props.sla());
    }

    @Bean
    TransactionalOperator transactionalOperator(ReactiveTransactionManager tm) {
        return TransactionalOperator.create(tm);
    }

    @Bean
    CorrelacionProvider correlacionProvider(ObjectProvider<Tracer> tracer) {
        return () -> {
            Tracer t = tracer.getIfAvailable();
            if (t != null && t.currentSpan() != null) {
                return t.currentSpan().context().traceId();
            }
            return UUID.randomUUID().toString().replace("-", "");
        };
    }

    @Bean
    TriageService triageService(PacienteRepository pacientes, AuditoriaRepository auditoria, OutboxRepository outbox,
                                ClasificadorTriage clasificador, PoliticaSla politicaSla, TransactionalOperator tx,
                                CorrelacionProvider correlacion, MeterRegistry metrics, Clock clock) {
        return new TriageService(pacientes, auditoria, outbox, clasificador, politicaSla, tx, correlacion, metrics, clock);
    }

    @Bean
    ReporteService reporteService(ReporteRepository repo) {
        return new ReporteService(repo);
    }
}
