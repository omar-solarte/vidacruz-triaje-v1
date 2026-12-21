package co.vidacruz.triage.infrastructure;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

/** Base de pruebas de integracion: PostgreSQL y Kafka reales (Testcontainers), servidor en puerto aleatorio. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient(timeout = "20000")
public abstract class AbstractIT {

    protected static final String API_KEY = "test-key-123";
    protected static final String TOPIC = "triaje.eventos";

    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("triage").withUsername("triage").withPassword("triage");
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.8.0");

    static {
        PG.start();
        KAFKA.start();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.r2dbc.url", () -> "r2dbc:postgresql://" + PG.getHost() + ":" + PG.getMappedPort(5432) + "/triage");
        r.add("spring.r2dbc.username", PG::getUsername);
        r.add("spring.r2dbc.password", PG::getPassword);
        r.add("spring.flyway.url", PG::getJdbcUrl);
        r.add("spring.flyway.user", PG::getUsername);
        r.add("spring.flyway.password", PG::getPassword);
        r.add("triage.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        r.add("triage.security.api-keys", () -> API_KEY);
        // Los niveles criticos conservan su SLA real; solo NO_URGENTE_2 vence en 2 s para probar el escalamiento
        r.add("triage.sla.NO_URGENTE_2", () -> "PT2S");
        r.add("triage.sla-monitor.interval", () -> "PT0.3S");
        r.add("triage.outbox.interval", () -> "PT0.2S");
        r.add("management.otlp.tracing.export.enabled", () -> "false");
    }

    @Autowired
    protected WebTestClient webTestClient;
    @Autowired
    protected DatabaseClient db;
    @Autowired
    protected ObjectMapper mapper;

    protected WebTestClient client;

    @BeforeEach
    void initClient() {
        client = webTestClient.mutate().defaultHeader("X-API-Key", API_KEY).build();
    }

    protected static Map<String, Object> pacienteJson(int fc, int pas, int pad, int spo2, double temp, int dolor, int gcs,
                                                       String queja) {
        return Map.of("nombreCompleto", "Paciente de Prueba", "edad", 45, "frecuenciaCardiaca", fc,
                "presionSistolica", pas, "presionDiastolica", pad, "spo2", spo2, "temperatura", temp,
                "dolor", dolor, "gcs", gcs, "quejaPrincipal", queja);
    }

    protected UUID registrar(Map<String, Object> body) {
        String id = client.post().uri("/triage/pacientes").bodyValue(body).exchange()
                .expectStatus().isCreated()
                .returnResult(Map.class).getResponseBody().blockFirst().get("id").toString();
        return UUID.fromString(id);
    }

    /** Lee de Kafka (desde el inicio) los eventos de un paciente hasta que pasa el timeout. */
    protected List<JsonNode> eventosKafka(UUID pacienteId, int esperados, Duration timeout) {
        Map<String, Object> cfg = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        List<JsonNode> out = new ArrayList<>();
        try (KafkaConsumer<String, String> c = new KafkaConsumer<>(cfg)) {
            c.subscribe(List.of(TOPIC));
            long fin = System.nanoTime() + timeout.toNanos();
            while (System.nanoTime() < fin && out.size() < esperados) {
                for (ConsumerRecord<String, String> rec : c.poll(Duration.ofMillis(300))) {
                    if (pacienteId.toString().equals(rec.key())) {
                        out.add(mapper.readTree(rec.value()));
                    }
                }
            }
            // un poco mas para detectar duplicados inesperados
            long extra = System.nanoTime() + Duration.ofMillis(800).toNanos();
            while (System.nanoTime() < extra) {
                for (ConsumerRecord<String, String> rec : c.poll(Duration.ofMillis(200))) {
                    if (pacienteId.toString().equals(rec.key())) {
                        out.add(mapper.readTree(rec.value()));
                    }
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return out;
    }
}
