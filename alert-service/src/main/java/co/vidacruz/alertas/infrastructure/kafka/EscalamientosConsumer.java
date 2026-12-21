package co.vidacruz.alertas.infrastructure.kafka;

import co.vidacruz.alertas.application.EventoTriaje;
import co.vidacruz.alertas.application.AlertaService;
import co.vidacruz.alertas.infrastructure.config.AlertasProperties;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.kafka.receiver.KafkaReceiver;
import reactor.kafka.receiver.ReceiverOptions;
import reactor.kafka.receiver.ReceiverRecord;
import reactor.util.retry.Retry;

/**
 * Consume triaje.eventos y emite alertas de escalamiento (RF-06). Procesamiento secuencial (concatMap) para conservar el orden por
 * particion y backpressure natural; el offset se confirma SOLO tras aplicar el efecto (at-least-once + idempotencia).
 */
@Component
public class EscalamientosConsumer implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(EscalamientosConsumer.class);

    private final AlertasProperties props;
    private final AlertaService alertas;
    private final MeterRegistry metrics;
    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private Disposable suscripcion;

    public EscalamientosConsumer(AlertasProperties props, AlertaService alertas, MeterRegistry metrics) {
        this.props = props;
        this.alertas = alertas;
        this.metrics = metrics;
    }

    ReceiverOptions<String, String> opciones() {
        AlertasProperties.Kafka k = props.kafka();
        Map<String, Object> cfg = new HashMap<>();
        cfg.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, k.bootstrapServers());
        cfg.put(ConsumerConfig.GROUP_ID_CONFIG, k.groupId());
        cfg.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        cfg.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        cfg.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "latest"); // grupo nuevo: NO re-alertar escalamientos historicos
        cfg.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        cfg.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 100);
        if (k.securityProtocol() != null && !k.securityProtocol().isBlank()) {
            cfg.put("security.protocol", k.securityProtocol());
            cfg.put("sasl.mechanism", k.saslMechanism());
            cfg.put("sasl.jaas.config", k.saslJaasConfig());
        }
        return ReceiverOptions.<String, String>create(cfg)
                .subscription(List.of(k.topic()))
                .commitInterval(Duration.ofSeconds(1))
                .commitBatchSize(50);
    }

    @Override
    public void start() {
        if (!props.kafka().consumerEnabled()) {
            return;
        }
        suscripcion = Mono.defer(() -> KafkaReceiver.create(opciones()).receive()
                        .concatMap(this::procesar, 1)
                        .then())
                // Si el broker cae, el consumidor se re-crea con backoff (la app sigue sirviendo lo que hay en Redis)
                .retryWhen(Retry.backoff(Long.MAX_VALUE, Duration.ofSeconds(1)).maxBackoff(Duration.ofSeconds(30))
                        .doBeforeRetry(s -> log.warn("Consumidor Kafka reiniciando tras error: {}", s.failure().toString())))
                .subscribe();
        log.info("Consumidor de {} iniciado (grupo {})", props.kafka().topic(), props.kafka().groupId());
    }

    private Mono<Void> procesar(ReceiverRecord<String, String> rec) {
        EventoTriaje evento;
        try {
            evento = mapper.readValue(rec.value(), EventoTriaje.class);
        } catch (Exception e) {
            // Mensaje venenoso: no se reintenta (nunca va a parsear). Se registra, se mide y se avanza.
            log.error("Evento malformado descartado (particion {} offset {}): {}", rec.partition(), rec.offset(), e.toString());
            metrics.counter("alertas.eventos", "resultado", "malformado").increment();
            rec.receiverOffset().acknowledge();
            return Mono.empty();
        }
        return alertas.procesar(evento)
                // Fallo transitorio (p.ej. Redis caido): reintento indefinido con backoff, sin confirmar el offset
                .retryWhen(Retry.backoff(Long.MAX_VALUE, Duration.ofMillis(500)).maxBackoff(Duration.ofSeconds(15))
                        .doBeforeRetry(s -> log.warn("Reintentando entrega de alerta del evento {}: {}", rec.key(), s.failure().toString())))
                .doOnSuccess(v -> rec.receiverOffset().acknowledge());
    }

    @Override
    public void stop() {
        if (suscripcion != null) {
            suscripcion.dispose();
        }
    }

    @Override
    public boolean isRunning() {
        return suscripcion != null && !suscripcion.isDisposed();
    }
}
