package co.vidacruz.triage.application;

import co.vidacruz.triage.domain.ClasificadorTriage;
import co.vidacruz.triage.domain.EstadoClinico;
import co.vidacruz.triage.domain.NivelTriage;
import co.vidacruz.triage.domain.Paciente;
import co.vidacruz.triage.domain.PacienteNoEncontradoException;
import co.vidacruz.triage.domain.PoliticaSla;
import co.vidacruz.triage.domain.TipoEvento;
import co.vidacruz.triage.domain.TransicionInvalidaException;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Casos de uso del nucleo clinico. Cada cambio de estado/flag = una transaccion que agrupa
 * (cambio + auditoria + outbox). No hay llamadas bloqueantes ni salientes a otros servicios.
 */
public class TriageService {

    private static final Logger log = LoggerFactory.getLogger(TriageService.class);

    private final PacienteRepository pacientes;
    private final AuditoriaRepository auditoria;
    private final OutboxRepository outbox;
    private final ClasificadorTriage clasificador;
    private final PoliticaSla politicaSla;
    private final TransactionalOperator tx;
    private final CorrelacionProvider correlacion;
    private final MeterRegistry metrics;
    private final Clock clock;

    public TriageService(PacienteRepository pacientes, AuditoriaRepository auditoria, OutboxRepository outbox,
                         ClasificadorTriage clasificador, PoliticaSla politicaSla, TransactionalOperator tx,
                         CorrelacionProvider correlacion, MeterRegistry metrics, Clock clock) {
        this.pacientes = pacientes;
        this.auditoria = auditoria;
        this.outbox = outbox;
        this.clasificador = clasificador;
        this.politicaSla = politicaSla;
        this.tx = tx;
        this.correlacion = correlacion;
        this.metrics = metrics;
        this.clock = clock;
    }

    /** RF-01 */
    public Mono<Paciente> registrar(RegistrarPacienteComando cmd) {
        return Mono.defer(() -> {
            Instant ahora = clock.instant();
            NivelTriage nivel = clasificador.clasificar(cmd.signos(), cmd.quejaPrincipal());
            Duration sla = politicaSla.de(nivel);
            Paciente nuevo = new Paciente(UUID.randomUUID(), cmd.nombreCompleto().trim(), cmd.edad(), cmd.signos(),
                    cmd.quejaPrincipal().trim(), nivel, politicaSla.minutos(nivel), EstadoClinico.REGISTRADO, false,
                    ahora, ahora.plus(sla), null, null, null, ahora, 1L);
            return tx.transactional(pacientes.insertar(nuevo)
                    .flatMap(p -> auditoria
                            .registrar(new AuditoriaEntrada(p.id(), TipoEvento.REGISTRO, null, EstadoClinico.REGISTRADO, ahora))
                            .then(outbox.guardar(evento(TipoEvento.REGISTRO, p, null, EstadoClinico.REGISTRADO, ahora, null)))
                            .thenReturn(p)));
        }).doOnSuccess(p -> {
            if (p != null) {
                metrics.counter("triage.clasificacion", "nivel", p.nivel().name()).increment();
                log.info("Paciente registrado id={} nivel={}", p.id(), p.nivel());
            }
        });
    }

    /** RF-02 */
    public Mono<Paciente> cambiarEstado(UUID id, EstadoClinico destino) {
        return pacientes.buscarPorId(id)
                .switchIfEmpty(Mono.error(new PacienteNoEncontradoException(id)))
                .flatMap(actual -> {
                    if (!actual.estado().puedePasarA(destino)) {
                        return Mono.error(transicionInvalida(actual.estado(), destino));
                    }
                    Instant ahora = clock.instant();
                    return tx.transactional(pacientes.cambiarEstado(id, actual.estado(), destino, ahora)
                            // 0 filas: otro actor cambio el estado entre la lectura y la escritura
                            .switchIfEmpty(Mono.defer(() -> pacientes.buscarPorId(id)
                                    .flatMap(ahoraEn -> Mono.<Paciente>error(transicionInvalida(ahoraEn.estado(), destino)))))
                            .flatMap(p -> auditoria
                                    .registrar(new AuditoriaEntrada(id, TipoEvento.paraTransicion(destino), actual.estado(), destino, ahora))
                                    .then(outbox.guardar(evento(TipoEvento.paraTransicion(destino), p, actual.estado(), destino, ahora, null)))
                                    .thenReturn(p)));
                });
    }

    /** RF-02 (GET) */
    public Mono<Paciente> obtener(UUID id) {
        return pacientes.buscarPorId(id).switchIfEmpty(Mono.error(new PacienteNoEncontradoException(id)));
    }

    public Flux<AuditoriaEntrada> auditoria(UUID id) {
        return pacientes.buscarPorId(id)
                .switchIfEmpty(Mono.error(new PacienteNoEncontradoException(id)))
                .flatMapMany(p -> auditoria.listarPorPaciente(id));
    }

    /**
     * RF-03 / RN-03. Cada candidato se escala en su propia transaccion; la idempotencia la da el UPDATE condicional.
     * @return cantidad de pacientes efectivamente escalados en esta pasada
     */
    public Mono<Long> escalarVencidos(int lote) {
        Instant ahora = clock.instant();
        return pacientes.idsConSlaVencido(ahora, lote)
                .concatMap(id -> escalar(id, ahora)
                        .onErrorResume(e -> {
                            log.error("Fallo al escalar paciente {}; se reintentara en el proximo ciclo", id, e);
                            return Mono.empty();
                        }))
                .count();
    }

    Mono<Paciente> escalar(UUID id, Instant ahora) {
        return tx.transactional(pacientes.escalar(id, ahora)
                .flatMap(p -> {
                    double minutos = Duration.between(p.fechaRegistro(), ahora).toMillis() / 60000.0;
                    return auditoria
                            .registrar(new AuditoriaEntrada(id, TipoEvento.ESCALAMIENTO, EstadoClinico.REGISTRADO, EstadoClinico.REGISTRADO, ahora))
                            .then(outbox.guardar(evento(TipoEvento.ESCALAMIENTO, p, EstadoClinico.REGISTRADO, EstadoClinico.REGISTRADO, ahora, minutos)))
                            .thenReturn(p);
                }))
                .doOnSuccess(p -> {
                    if (p != null) {
                        metrics.counter("triage.escalamientos", "nivel", p.nivel().name()).increment();
                        log.warn("Paciente escalado id={} nivel={} sla={}min", p.id(), p.nivel(), p.slaMinutos());
                    }
                });
    }

    private TransicionInvalidaException transicionInvalida(EstadoClinico desde, EstadoClinico hacia) {
        return new TransicionInvalidaException("Transicion invalida: " + desde + " -> " + hacia
                + ". Transiciones permitidas desde " + desde + ": "
                + (desde.transicionesValidas().isEmpty() ? "ninguna (estado terminal)" : desde.transicionesValidas()));
    }

    private EventoTriaje evento(TipoEvento tipo, Paciente p, EstadoClinico anterior, EstadoClinico nuevo,
                                Instant ahora, Double minutosEnEspera) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("nivel", p.nivel().name());
        payload.put("nivelNumero", p.nivel().numero());
        payload.put("estadoAnterior", anterior == null ? null : anterior.name());
        payload.put("estadoNuevo", nuevo.name());
        payload.put("slaMinutos", p.slaMinutos());
        if (minutosEnEspera != null) {
            payload.put("minutosEnEspera", Math.round(minutosEnEspera * 100.0) / 100.0);
        }
        return new EventoTriaje(UUID.randomUUID(), tipo.nombreEvento(), 1, ahora, correlacion.actual(),
                p.id(), p.version(), payload);
    }
}
