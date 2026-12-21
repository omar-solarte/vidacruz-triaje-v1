package co.vidacruz.alertas.infrastructure.config;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "alertas")
public record AlertasProperties(Webhook webhook, Kafka kafka, Security security) {

    public AlertasProperties {
        webhook = webhook == null ? new Webhook("", 3, Duration.ofMillis(500)) : webhook;
        kafka = kafka == null ? new Kafka("localhost:9092", "triaje.eventos", "alertas-medicas", true, null, null, null) : kafka;
        security = security == null ? new Security(List.of()) : security;
    }

    /** url vacia = canal webhook desactivado. */
    public record Webhook(String url, int reintentos, Duration backoff) {
    }

    public record Kafka(String bootstrapServers, String topic, String groupId, boolean consumerEnabled,
                        String securityProtocol, String saslMechanism, String saslJaasConfig) {
    }

    public record Security(List<String> apiKeys) {
    }
}
