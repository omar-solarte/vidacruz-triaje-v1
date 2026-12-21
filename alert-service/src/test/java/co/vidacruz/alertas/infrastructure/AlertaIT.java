package co.vidacruz.alertas.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/** RF-06 de punta a punta: Kafka real -> alerta -> SSE y /recientes, con deduplicacion en Redis real. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient(timeout = "30000")
class AlertaIT {

    static final String KEY = "test-key-alertas";
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.8.0");

    static {
        REDIS.start();
        KAFKA.start();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.data.redis.host", REDIS::getHost);
        r.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        r.add("alertas.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        r.add("alertas.security.api-keys", () -> KEY);
        r.add("management.otlp.tracing.export.enabled", () -> "false");
    }

    @Autowired
    WebTestClient web;

    static void publicar(String json, UUID key) {
        Map<String, Object> cfg = Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        try (KafkaProducer<String, String> p = new KafkaProducer<>(cfg)) {
            p.send(new ProducerRecord<>("triaje.eventos", key.toString(), json)).get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String evento(String tipo, UUID eventId, UUID paciente) {
        return """
                {"eventId":"%s","eventType":"%s","schemaVersion":1,"occurredAt":"2026-10-29T14:00:00Z","correlationId":"c1",
                 "pacienteId":"%s","version":2,
                 "payload":{"nivel":"CRITICO","nivelNumero":1,"estadoAnterior":"REGISTRADO","estadoNuevo":"REGISTRADO",
                            "slaMinutos":5,"minutosEnEspera":7.5}}""".formatted(eventId, tipo, paciente);
    }

    @Test
    void escalamientoLlegaPorSseYSeDeduplica() throws Exception {
        WebTestClient client = web.mutate().defaultHeader("X-API-Key", KEY).build();
        UUID paciente = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();

        // Suscriptor SSE conectado antes de publicar
        var recibidos = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var sub = client.get().uri("/alertas/stream").accept(MediaType.TEXT_EVENT_STREAM).exchange()
                .expectStatus().isOk().returnResult(String.class).getResponseBody()
                .filter(s -> s.contains(paciente.toString())).subscribe(recibidos::add);
        Thread.sleep(1500); // la suscripcion del consumidor Kafka (latest) debe estar asignada antes de publicar

        publicar(evento("paciente_registrado", UUID.randomUUID(), paciente), paciente); // no genera alerta
        publicar(evento("paciente_escalado", eventId, paciente), paciente);
        publicar(evento("paciente_escalado", eventId, paciente), paciente);            // duplicado at-least-once

        await().atMost(Duration.ofSeconds(30)).until(() -> !recibidos.isEmpty());
        Thread.sleep(1500);
        sub.dispose();
        assertThat(recibidos).hasSize(1);
        assertThat(recibidos.get(0)).contains("CRITICO").contains("SLA de 5 min");

        List<Map> recientes = client.get().uri("/alertas/recientes").exchange().expectStatus().isOk()
                .returnResult(Map.class).getResponseBody().collectList().block();
        assertThat(recientes).filteredOn(m -> paciente.toString().equals(m.get("pacienteId"))).hasSize(1);
    }

    @Test
    void endpointsRequierenApiKey() {
        web.get().uri("/alertas/recientes").exchange().expectStatus().isUnauthorized();
        web.get().uri("/alertas/stream").exchange().expectStatus().isUnauthorized();
        web.get().uri("/actuator/health/readiness").exchange().expectStatus().isOk();
    }
}
