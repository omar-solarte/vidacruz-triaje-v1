package co.vidacruz.triage.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Resiliencia ante la caida de Kafka (ADR-003): el triaje sigue aceptando pacientes, los eventos quedan en el outbox y,
 * al volver Kafka, se publican exactamente una vez. Kafka se "cae" pausando su contenedor (SIGSTOP), de modo que el
 * productor real agota sus reintentos y se ejercita la ruta de error del relay.
 */
class OutboxKafkaCaidoIT extends AbstractIT {

    private long pendientes(UUID id) {
        return db.sql("SELECT count(*) AS n FROM outbox_event WHERE paciente_id = :id AND published_at IS NULL")
                .bind("id", id).map((row, md) -> row.get("n", Long.class)).one().block();
    }

    private void pausarKafka() {
        KAFKA.getDockerClient().pauseContainerCmd(KAFKA.getContainerId()).exec();
    }

    private void reanudarKafka() {
        try {
            KAFKA.getDockerClient().unpauseContainerCmd(KAFKA.getContainerId()).exec();
        } catch (Exception yaReanudado) {
            // si ya estaba en marcha no hay nada que hacer
        }
    }

    @Test
    void conKafkaCaidoElTriajeSigueYLosEventosSePublicanAlRecuperarse() {
        pausarKafka();
        UUID a;
        UUID b;
        try {
            // El registro NO depende de Kafka: responde 201 y el paciente se puede leer
            a = registrar(pacienteJson(130, 180, 110, 97, 36.8, 8, 15, "Dolor toracico"));
            b = registrar(pacienteJson(70, 115, 75, 99, 36.4, 0, 15, "Renovacion de recetario"));
            client.get().uri("/triage/pacientes/" + a).exchange().expectStatus().isOk();

            // Los eventos quedan retenidos en el outbox
            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                assertThat(pendientes(a)).isEqualTo(1);
                assertThat(pendientes(b)).isGreaterThanOrEqualTo(1);
            });

            // Se mantiene la caida mas que el delivery.timeout del productor (10 s): el relay falla y reintenta,
            // pero no pierde ni marca como publicado ningun evento. El paciente b (SLA de 2 s en pruebas) ademas
            // ESCALA sin Kafka: el monitor de SLA tampoco depende del broker, y su evento tambien queda retenido.
            await().pollDelay(Duration.ofSeconds(12)).atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
                assertThat(pendientes(a)).as("a: solo paciente_registrado").isEqualTo(1);
                assertThat(pendientes(b)).as("b: paciente_registrado + paciente_escalado").isEqualTo(2);
            });
            client.get().uri("/actuator/health/readiness").exchange().expectStatus().isOk(); // readiness no depende de Kafka
        } finally {
            reanudarKafka();
        }

        // Recuperacion: el relay publica lo retenido
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            assertThat(pendientes(a)).isZero();
            assertThat(pendientes(b)).isZero();
        });
        // La entrega es at-least-once (ADR-003): un envio en vuelo al congelar el broker puede llegar dos veces con el mismo
        // eventId. Se comprueba que no se pierde nada y que, deduplicando como hacen los consumidores, el orden es correcto.
        List<JsonNode> deA = sinDuplicados(eventosKafka(a, 1, Duration.ofSeconds(20)));
        assertThat(deA).as("a: un evento, sin perdidas").hasSize(1);
        assertThat(deA.get(0).path("eventType").asText()).isEqualTo("paciente_registrado");

        List<JsonNode> deB = sinDuplicados(eventosKafka(b, 2, Duration.ofSeconds(20)));
        assertThat(deB).as("b: dos eventos, en orden").extracting(e -> e.path("eventType").asText())
                .containsExactly("paciente_registrado", "paciente_escalado");
    }

    private static List<JsonNode> sinDuplicados(List<JsonNode> eventos) {
        java.util.Map<String, JsonNode> porId = new java.util.LinkedHashMap<>();
        eventos.forEach(e -> porId.putIfAbsent(e.path("eventId").asText(), e));
        return List.copyOf(porId.values());
    }
}
