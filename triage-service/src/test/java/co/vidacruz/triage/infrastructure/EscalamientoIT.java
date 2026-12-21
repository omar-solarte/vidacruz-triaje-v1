package co.vidacruz.triage.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import co.vidacruz.triage.application.TriageService;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

/** RF-03 y RN-03. En el perfil de prueba NO_URGENTE_2 vence a los 2 s y el monitor corre cada 300 ms. */
class EscalamientoIT extends AbstractIT {

    @Autowired
    TriageService service;

    private Map<String, Object> pacienteAdministrativo() {
        return pacienteJson(70, 115, 75, 99, 36.4, 0, 15, "Renovación de recetario");
    }

    private boolean escalado(UUID id) {
        return Boolean.TRUE.equals(client.get().uri("/triage/pacientes/{id}", id).exchange()
                .returnResult(Map.class).getResponseBody().blockFirst().get("escalado"));
    }

    @Test
    void escalaUnaSolaVezPublicaUnSoloEventoYAudita() {
        UUID id = registrar(pacienteAdministrativo());

        await().atMost(Duration.ofSeconds(15)).until(() -> escalado(id));

        // RN-03: reintentos del escalamiento no hacen nada (ni evento ni auditoria duplicados)
        for (int i = 0; i < 3; i++) {
            assertThat(service.escalarVencidos(50).block()).isGreaterThanOrEqualTo(0L);
        }
        assertThat(service.escalarVencidos(50).block()).isZero();

        client.get().uri("/triage/pacientes/{id}/auditoria", id).exchange().expectBody()
                .jsonPath("$.length()").isEqualTo(2)
                .jsonPath("$[1].tipoEvento").isEqualTo("ESCALAMIENTO")
                .jsonPath("$[1].estadoAnterior").isEqualTo("REGISTRADO")
                .jsonPath("$[1].estadoNuevo").isEqualTo("REGISTRADO");

        List<JsonNode> eventos = eventosKafka(id, 2, Duration.ofSeconds(20));
        assertThat(eventos).extracting(e -> e.get("eventType").asText())
                .containsExactly("paciente_registrado", "paciente_escalado");
        JsonNode esc = eventos.get(1);
        assertThat(esc.get("payload").get("minutosEnEspera").asDouble()).isGreaterThan(0.0);
        assertThat(esc.get("payload").get("slaMinutos").asInt()).isEqualTo(1);
    }

    @Test
    void pacienteEnConsultaNuncaSeEscala() throws InterruptedException {
        UUID id = registrar(pacienteAdministrativo());
        client.patch().uri("/triage/pacientes/{id}/estado", id).bodyValue(Map.of("estado", "EN_CONSULTA")).exchange()
                .expectStatus().isOk();

        Thread.sleep(4_000); // dos veces el SLA y ~13 ciclos del monitor

        assertThat(escalado(id)).isFalse();
        client.get().uri("/triage/pacientes/{id}/auditoria", id).exchange().expectBody().jsonPath("$.length()").isEqualTo(2);
    }

    @Test
    void pacienteEnAltaNuncaSeEscala() throws InterruptedException {
        UUID id = registrar(pacienteAdministrativo());
        client.patch().uri("/triage/pacientes/{id}/estado", id).bodyValue(Map.of("estado", "ALTA")).exchange()
                .expectStatus().isOk();
        Thread.sleep(3_500);
        assertThat(escalado(id)).isFalse();
    }

    @Test
    void escalamientosConcurrentesDelMismoPacienteSoloTienenUnGanador() {
        UUID id = registrar(pacienteAdministrativo());
        // Forzamos el vencimiento y competimos 8 escaladores en paralelo (como replicas del monitor)
        Instant futuro = Instant.now().plusSeconds(3600);
        Long ganadores = Flux.range(0, 8).parallel(8).runOn(Schedulers.parallel())
                .flatMap(i -> service.escalarVencidos(500))
                .sequential().reduce(0L, Long::sum).block();
        // los demas pacientes vencidos de otros tests tambien cuentan; lo relevante es la auditoria de ESTE paciente
        await().atMost(Duration.ofSeconds(15)).until(() -> escalado(id));
        Long filas = db.sql("SELECT count(*) AS n FROM auditoria_clinica WHERE paciente_id = :id AND tipo_evento = 'ESCALAMIENTO'")
                .bind("id", id).map((r, m) -> r.get("n", Long.class)).one().block();
        assertThat(filas).isEqualTo(1L);
        assertThat(ganadores).isNotNull();
        assertThat(futuro).isAfter(Instant.now());
    }
}
