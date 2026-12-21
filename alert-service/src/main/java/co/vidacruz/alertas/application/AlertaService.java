package co.vidacruz.alertas.application;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Convierte paciente_escalado en alerta y la entrega a todos los canales de forma aislada:
 * un canal caido nunca impide a los demas (ni bloquea el consumo del topic).
 */
public class AlertaService {

    private static final Logger log = LoggerFactory.getLogger(AlertaService.class);
    static final String TIPO_ESCALADO = "paciente_escalado";

    private final List<AlertChannel> canales;
    private final AlertaDeduplicador deduplicador;
    private final MeterRegistry metrics;

    public AlertaService(List<AlertChannel> canales, AlertaDeduplicador deduplicador, MeterRegistry metrics) {
        this.canales = canales;
        this.deduplicador = deduplicador;
        this.metrics = metrics;
    }

    public Mono<Void> procesar(EventoTriaje e) {
        if (e == null || !TIPO_ESCALADO.equals(e.eventType()) || e.eventId() == null || e.pacienteId() == null
                || e.payload() == null || e.payload().nivelNumero() == null) {
            return Mono.empty(); // no es un escalamiento (o es invalido): ignorar
        }
        return deduplicador.reservar(e.eventId())
                .filter(primera -> primera)
                .switchIfEmpty(Mono.fromRunnable(() -> metrics.counter("alertas.duplicadas").increment()).then(Mono.empty()))
                .map(x -> construir(e))
                .flatMap(a -> Flux.fromIterable(canales)
                        .flatMap(c -> c.enviar(a)
                                .doOnSuccess(v -> metrics.counter("alertas.entregadas", "canal", c.nombre(), "resultado", "ok").increment())
                                .onErrorResume(err -> {
                                    metrics.counter("alertas.entregadas", "canal", c.nombre(), "resultado", "fallida").increment();
                                    log.error("Canal '{}' no pudo entregar la alerta {}: {}", c.nombre(), a.alertaId(), err.toString());
                                    return Mono.empty();
                                }))
                        .then());
    }

    static Alerta construir(EventoTriaje e) {
        EventoTriaje.Payload p = e.payload();
        int sla = p.slaMinutos() == null ? 0 : p.slaMinutos();
        String espera = p.minutosEnEspera() == null ? "" : String.format(Locale.ROOT, " (esperando %.1f min)", p.minutosEnEspera());
        String nivel = p.nivel() == null ? "N" + p.nivelNumero() : p.nivel();
        String mensaje = "ESCALAMIENTO - Nivel " + nivel + " (" + p.nivelNumero() + "): el paciente " + e.pacienteId()
                + " supero el SLA de " + sla + " min" + espera + ". Detalle: GET /triage/pacientes/" + e.pacienteId();
        return new Alerta(e.eventId(), e.pacienteId(), nivel, p.nivelNumero(), sla, p.minutosEnEspera(), mensaje,
                e.occurredAt(), e.correlationId());
    }
}
