package co.vidacruz.asistente.infrastructure.config;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "asistente")
public record AsistenteProperties(Rag rag, Llm llm, Kafka kafka, Security security) {

    public AsistenteProperties {
        rag = rag == null ? new Rag(0.40, 4, "classpath:protocolos/*.md") : rag;
        llm = llm == null ? new Llm(Duration.ofSeconds(15), 10, 50f, Duration.ofSeconds(30), 3) : llm;
        kafka = kafka == null ? new Kafka("localhost:9092", "triaje.eventos", "asistente-vista-urgencias", true, null, null, null) : kafka;
        security = security == null ? new Security(List.of()) : security;
    }

    public record Rag(double minSimilarity, int topK, String protocolosLocation) {
    }

    public record Llm(Duration timeout, int windowSize, float failureRateThreshold, Duration openDuration,
                      int halfOpenCalls) {
    }

    public record Kafka(String bootstrapServers, String topic, String groupId, boolean consumerEnabled,
                        String securityProtocol, String saslMechanism, String saslJaasConfig) {
    }

    public record Security(List<String> apiKeys) {
    }
}
