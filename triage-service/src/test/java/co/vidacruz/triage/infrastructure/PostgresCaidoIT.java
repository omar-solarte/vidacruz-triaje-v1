package co.vidacruz.triage.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Resiliencia ante la caida de PostgreSQL: el registro responde 503 claro con Retry-After (no 500), el readiness baja
 * (el pod sale del balanceo) pero el liveness sigue OK (no se reinicia), y al volver la base el servicio se recupera
 * solo, con el pool de conexiones R2DBC sano y sin perder el paciente registrado antes de la caida.
 * PostgreSQL se "cae" pausando su contenedor (SIGSTOP), de modo que las conexiones del pool quedan colgadas como en una caida de red.
 */
class PostgresCaidoIT extends AbstractIT {

    private int readiness() {
        return client.get().uri("/actuator/health/readiness").exchange().returnResult(String.class).getStatus().value();
    }

    private void pausarPostgres() {
        PG.getDockerClient().pauseContainerCmd(PG.getContainerId()).exec();
    }

    private void reanudarPostgres() {
        try {
            PG.getDockerClient().unpauseContainerCmd(PG.getContainerId()).exec();
        } catch (Exception yaReanudado) {
            // ya estaba en marcha
        }
    }

    @Test
    void conPostgresCaidoElRegistroDa503ElReadinessBajaYAlRecuperarseTodoVuelve() {
        UUID previo = registrar(pacienteJson(130, 180, 110, 97, 36.8, 8, 15, "Dolor toracico"));
        assertThat(readiness()).isEqualTo(200);

        pausarPostgres();
        try {
            // 503 claro (problem+json con Retry-After), sin filtrar detalles internos
            client.post().uri("/triage/pacientes")
                    .bodyValue(pacienteJson(70, 115, 75, 99, 36.4, 0, 15, "Renovacion de recetario"))
                    .exchange()
                    .expectStatus().isEqualTo(503)
                    .expectHeader().exists("Retry-After")
                    .expectHeader().contentTypeCompatibleWith("application/problem+json")
                    .expectBody().jsonPath("$.detail").value(d -> assertThat(d.toString()).doesNotContain("r2dbc", "postgres", "jdbc"));
            // El pod sale del balanceo (readiness) pero no se reinicia (liveness)
            await().atMost(Duration.ofSeconds(40)).untilAsserted(() -> assertThat(readiness()).isEqualTo(503));
            client.get().uri("/actuator/health/liveness").exchange().expectStatus().isOk();
        } finally {
            reanudarPostgres();
        }

        // Recuperacion automatica: el pool se repone y vuelven readiness y registro
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> assertThat(readiness()).isEqualTo(200));
        UUID posterior = await().atMost(Duration.ofSeconds(60)).ignoreExceptions()
                .until(() -> registrar(pacienteJson(70, 115, 75, 99, 36.4, 0, 15, "Renovacion de recetario")), id -> id != null);
        client.get().uri("/triage/pacientes/" + posterior).exchange().expectStatus().isOk();
        // El paciente registrado antes de la caida sigue ahi
        client.get().uri("/triage/pacientes/" + previo).exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.nivel").isEqualTo("CRITICO");
    }
}
