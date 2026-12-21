package co.vidacruz.triage.infrastructure.kafka;

import co.vidacruz.triage.application.TriageService;
import co.vidacruz.triage.infrastructure.config.TriageProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * RF-03: proceso de fondo reactivo (Flux.interval). Intervalo y lote configurables.
 * Es seguro con varias replicas: la idempotencia esta en el UPDATE condicional (RN-03).
 */
@Component
public class SlaMonitor implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(SlaMonitor.class);

    private final TriageService service;
    private final TriageProperties props;
    private Disposable ciclo;

    public SlaMonitor(TriageService service, TriageProperties props) {
        this.service = service;
        this.props = props;
    }

    @Override
    public void start() {
        TriageProperties.SlaMonitor cfg = props.slaMonitor();
        if (!cfg.enabled()) {
            return;
        }
        ciclo = Flux.interval(cfg.interval())
                .onBackpressureDrop()
                .concatMap(t -> service.escalarVencidos(cfg.batchSize())
                        .doOnNext(n -> {
                            if (n > 0) {
                                log.info("Monitor SLA: {} paciente(s) escalado(s)", n);
                            }
                        })
                        .onErrorResume(e -> {
                            log.error("Fallo en el ciclo del monitor SLA", e);
                            return Mono.empty();
                        }), 1)
                .subscribe();
        log.info("Monitor SLA iniciado (intervalo {}, lote {})", cfg.interval(), cfg.batchSize());
    }

    @Override
    public void stop() {
        if (ciclo != null) {
            ciclo.dispose();
        }
    }

    @Override
    public boolean isRunning() {
        return ciclo != null && !ciclo.isDisposed();
    }
}
