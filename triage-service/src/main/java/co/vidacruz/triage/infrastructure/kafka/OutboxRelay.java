package co.vidacruz.triage.infrastructure.kafka;

import co.vidacruz.triage.infrastructure.config.TriageProperties;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.kafka.sender.KafkaSender;
import reactor.kafka.sender.SenderOptions;
import reactor.kafka.sender.SenderRecord;

/**
 * Relay del Transactional Outbox (ADR-003). Publica en orden, un registro a la vez (max.in.flight=1),
 * bajo un advisory lock transaccional para que solo una replica publique a la vez.
 * Garantia: at-least-once. Los consumidores son idempotentes.
 */
@Component
public class OutboxRelay implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final long ADVISORY_LOCK_KEY = 7_340_001L;

    record Pendiente(long seq, UUID pacienteId, String tipo, String payload) {
    }

    private final DatabaseClient db;
    private final TransactionalOperator tx;
    private final TriageProperties props;
    private final KafkaSender<String, String> sender;
    private final AtomicLong pendientes = new AtomicLong();
    private Disposable ciclo;
    private Disposable purga;
    private volatile boolean running;

    public OutboxRelay(DatabaseClient db, TransactionalOperator tx, TriageProperties props, MeterRegistry metrics) {
        this.db = db;
        this.tx = tx;
        this.props = props;
        this.sender = KafkaSender.create(senderOptions(props));
        Gauge.builder("triage.outbox.pendientes", pendientes, AtomicLong::get)
                .description("Eventos en el outbox aun no publicados en Kafka").register(metrics);
    }

    static SenderOptions<String, String> senderOptions(TriageProperties props) {
        Map<String, Object> cfg = new HashMap<>();
        TriageProperties.Kafka k = props.kafka();
        cfg.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, k.bootstrapServers());
        cfg.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        cfg.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        cfg.put(ProducerConfig.ACKS_CONFIG, "all");
        cfg.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        cfg.put(ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, 1);
        cfg.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 10_000);
        cfg.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 5_000);
        cfg.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, 5_000);
        cfg.put(ProducerConfig.CLIENT_ID_CONFIG, "triage-outbox-relay");
        if (k.securityProtocol() != null && !k.securityProtocol().isBlank()) {
            cfg.put("security.protocol", k.securityProtocol());
            cfg.put("sasl.mechanism", k.saslMechanism());
            cfg.put("sasl.jaas.config", k.saslJaasConfig());
        }
        return SenderOptions.create(cfg);
    }

    /** Un ciclo de publicacion. Visible para tests. */
    public Mono<Long> publicarPendientes() {
        int lote = props.outbox().batchSize();
        Mono<Long> trabajo = db.sql("SELECT pg_try_advisory_xact_lock(:k) AS ok")
                .bind("k", ADVISORY_LOCK_KEY)
                .map((row, md) -> Boolean.TRUE.equals(row.get("ok", Boolean.class)))
                .one()
                .filter(Boolean::booleanValue)
                .flatMap(lock -> leerPendientes(lote).collectList())
                .filter(lista -> !lista.isEmpty())
                .flatMap(lista -> enviarEnOrden(lista)
                        .flatMap(this::marcarPublicados));
        return tx.transactional(trabajo).defaultIfEmpty(0L);
    }

    private Flux<Pendiente> leerPendientes(int lote) {
        return db.sql("""
                        SELECT seq, paciente_id, event_type, CAST(payload AS text) AS payload
                        FROM outbox_event WHERE published_at IS NULL ORDER BY seq LIMIT :lote""")
                .bind("lote", lote)
                .map((row, md) -> new Pendiente(row.get("seq", Long.class), row.get("paciente_id", UUID.class),
                        row.get("event_type", String.class), row.get("payload", String.class)))
                .all();
    }

    /** Envia secuencialmente; ante el primer fallo se detiene y devuelve lo publicado hasta ahi. */
    private Mono<List<Long>> enviarEnOrden(List<Pendiente> lista) {
        List<Long> enviados = new ArrayList<>();
        return Flux.fromIterable(lista)
                .concatMap(p -> {
                    ProducerRecord<String, String> rec = new ProducerRecord<>(props.kafka().topic(), null,
                            p.pacienteId().toString(), p.payload());
                    rec.headers().add("eventType", p.tipo().getBytes(StandardCharsets.UTF_8));
                    return sender.send(Mono.just(SenderRecord.create(rec, p.seq()))).next()
                            .flatMap(r -> r.exception() != null ? Mono.<Long>error(r.exception()) : Mono.just(p.seq()));
                })
                .doOnNext(enviados::add)
                .onErrorResume(e -> {
                    log.warn("Kafka no disponible o rechazo el envio; quedan {} eventos pendientes. Causa: {}",
                            lista.size() - enviados.size(), e.toString());
                    return Flux.empty();
                })
                .then(Mono.fromSupplier(() -> enviados));
    }

    private Mono<Long> marcarPublicados(List<Long> seqs) {
        if (seqs.isEmpty()) {
            return Mono.just(0L);
        }
        return db.sql("UPDATE outbox_event SET published_at = now() WHERE seq = ANY(:seqs)")
                .bind("seqs", seqs.toArray(new Long[0]))
                .fetch().rowsUpdated()
                .thenReturn((long) seqs.size());
    }

    private Mono<Void> actualizarGaugeYPurgar() {
        return db.sql("SELECT count(*) AS n FROM outbox_event WHERE published_at IS NULL")
                .map((row, md) -> row.get("n", Long.class)).one()
                .doOnNext(pendientes::set).then();
    }

    private Mono<Long> purgarPublicados() {
        return db.sql("DELETE FROM outbox_event WHERE published_at < now() - make_interval(secs => :s)")
                .bind("s", (double) props.outbox().retention().toSeconds())
                .fetch().rowsUpdated();
    }

    @Override
    public void start() {
        if (!props.outbox().enabled()) {
            return;
        }
        ciclo = Flux.interval(props.outbox().interval())
                .onBackpressureDrop()
                .concatMap(t -> publicarPendientes()
                        .then(actualizarGaugeYPurgar())
                        .onErrorResume(e -> {
                            log.error("Fallo en el ciclo del outbox relay", e);
                            return Mono.empty();
                        }), 1)
                .subscribe();
        purga = Flux.interval(Duration.ofHours(1))
                .concatMap(t -> purgarPublicados().onErrorResume(e -> Mono.empty()))
                .subscribe(n -> log.info("Outbox: {} eventos publicados purgados", n));
        running = true;
        log.info("Outbox relay iniciado (intervalo {}, lote {})", props.outbox().interval(), props.outbox().batchSize());
    }

    @Override
    public void stop() {
        if (ciclo != null) {
            ciclo.dispose();
        }
        if (purga != null) {
            purga.dispose();
        }
        sender.close();
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
