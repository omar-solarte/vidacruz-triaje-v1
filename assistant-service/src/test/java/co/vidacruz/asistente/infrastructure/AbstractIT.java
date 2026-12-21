package co.vidacruz.asistente.infrastructure;

import co.vidacruz.asistente.application.FakeLlm;
import co.vidacruz.asistente.application.HashingEmbeddingModel;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient(timeout = "20000")
@org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability
@Import(AbstractIT.FakesConfig.class)
abstract class AbstractIT {

    static final String API_KEY = "test-key-asistente";
    static final String TOPIC = "triaje.eventos";

    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.8.0");

    static {
        REDIS.start();
        KAFKA.start();
    }

    @TestConfiguration
    static class FakesConfig {
        @Bean
        @Primary
        HashingEmbeddingModel hashingEmbeddingModel() {
            return new HashingEmbeddingModel();
        }

        @Bean
        @Primary
        FakeLlm fakeLlm() {
            return new FakeLlm();
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.data.redis.host", REDIS::getHost);
        r.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        r.add("asistente.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        r.add("asistente.security.api-keys", () -> API_KEY);
        r.add("asistente.rag.min-similarity", () -> "0.30");
        r.add("asistente.llm.window-size", () -> "100"); // el circuito no se abre en estas pruebas (ver RagServiceTest)
        r.add("management.otlp.tracing.export.enabled", () -> "false");
    }

    @Autowired
    WebTestClient webTestClient;
    @Autowired
    ReactiveStringRedisTemplate redis;
    @Autowired
    FakeLlm llm;
    @Autowired
    HashingEmbeddingModel embeddings;

    WebTestClient client;

    @BeforeEach
    void init() {
        client = webTestClient.mutate().defaultHeader("X-API-Key", API_KEY).build();
        llm.reset();
        embeddings.fallar(null);
        redis.getConnectionFactory().getReactiveConnection().serverCommands().flushAll().block();
    }

    static String evento(String tipo, UUID paciente, int nivelNumero, long version) {
        String[] nombres = {"CRITICO", "URGENTE", "URGENTE_2", "NO_URGENTE", "NO_URGENTE_2"};
        return """
                {"eventId":"%s","eventType":"%s","schemaVersion":1,"occurredAt":"2026-10-29T14:00:%02d.000Z",
                 "correlationId":"c","pacienteId":"%s","version":%d,
                 "payload":{"nivel":"%s","nivelNumero":%d,"estadoNuevo":"REGISTRADO","slaMinutos":5,"campoFuturo":"x"}}"""
                .formatted(UUID.randomUUID(), tipo, version % 60, paciente, version, nombres[nivelNumero - 1], nivelNumero);
    }

    static void publicar(UUID paciente, String json) {
        publicarRaw(paciente.toString(), json);
    }

    static void publicarRaw(String key, String json) {
        Map<String, Object> cfg = Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        try (KafkaProducer<String, String> p = new KafkaProducer<>(cfg)) {
            p.send(new ProducerRecord<>(TOPIC, key, json)).get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
