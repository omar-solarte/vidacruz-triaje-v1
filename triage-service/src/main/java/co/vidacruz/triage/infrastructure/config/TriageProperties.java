package co.vidacruz.triage.infrastructure.config;

import co.vidacruz.triage.domain.NivelTriage;
import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Todo lo configurable del servicio (SLA, intervalos, Kafka). */
@ConfigurationProperties(prefix = "triage")
public record TriageProperties(
        Map<NivelTriage, Duration> sla,
        SlaMonitor slaMonitor,
        Outbox outbox,
        Kafka kafka,
        Security security) {

    public TriageProperties {
        slaMonitor = slaMonitor == null ? new SlaMonitor(true, Duration.ofSeconds(15), 100) : slaMonitor;
        outbox = outbox == null ? new Outbox(true, Duration.ofMillis(500), 100, Duration.ofDays(7)) : outbox;
        kafka = kafka == null ? new Kafka("localhost:9092", "triaje.eventos", null, null, null) : kafka;
        security = security == null ? new Security(java.util.List.of()) : security;
    }

    public record SlaMonitor(boolean enabled, Duration interval, int batchSize) {
    }

    public record Outbox(boolean enabled, Duration interval, int batchSize, Duration retention) {
    }

    /** securityProtocol/saslMechanism/saslJaasConfig son opcionales (Event Hubs / Kafka con SASL). */
    public record Kafka(String bootstrapServers, String topic, String securityProtocol, String saslMechanism,
                        String saslJaasConfig) {
    }

    public record Security(java.util.List<String> apiKeys) {
    }
}
