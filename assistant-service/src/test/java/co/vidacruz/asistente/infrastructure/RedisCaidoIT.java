package co.vidacruz.asistente.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Resiliencia ante la caida de Redis (docs/01-arquitectura.md, seccion 7): la vista responde 503 claro con Retry-After,
 * el readiness del asistente baja (sale del balanceo), el consumidor no pierde eventos y todo se recupera solo.
 * Redis se "cae" pausando su contenedor (SIGSTOP): los comandos agotan su timeout, como en una caida real de red.
 */
class RedisCaidoIT extends AbstractIT {

    private long total() {
        Map<?, ?> body = client.get().uri("/asistente/estado-urgencias").exchange()
                .returnResult(Map.class).getResponseBody().blockFirst();
        return ((Number) body.get("totalActivos")).longValue();
    }

    private int estadoVista() {
        return client.get().uri("/asistente/estado-urgencias").exchange().returnResult(String.class).getStatus().value();
    }

    private int readiness() {
        return client.get().uri("/actuator/health/readiness").exchange().returnResult(String.class).getStatus().value();
    }

    private void pausarRedis() {
        REDIS.getDockerClient().pauseContainerCmd(REDIS.getContainerId()).exec();
    }

    private void reanudarRedis() {
        try {
            REDIS.getDockerClient().unpauseContainerCmd(REDIS.getContainerId()).exec();
        } catch (Exception yaReanudado) {
            // ya estaba en marcha
        }
    }

    @Test
    void conRedisCaidoLaVistaResponde503ElReadinessBajaYAlRecuperarseNoSePierdeNingunEvento() {
        UUID antes = UUID.randomUUID();
        UUID durante = UUID.randomUUID();
        publicar(antes, evento("paciente_registrado", antes, 1, 1));
        await().atMost(Duration.ofSeconds(30)).until(() -> total() == 1);
        assertThat(readiness()).isEqualTo(200);

        pausarRedis();
        try {
            // La vista responde 503 claro (problem+json con Retry-After), no 500
            client.get().uri("/asistente/estado-urgencias").exchange()
                    .expectStatus().isEqualTo(503)
                    .expectHeader().exists("Retry-After")
                    .expectHeader().contentTypeCompatibleWith("application/problem+json");
            // El pod sale del balanceo pero no se reinicia (liveness sigue OK)
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(readiness()).isEqualTo(503));
            client.get().uri("/actuator/health/liveness").exchange().expectStatus().isOk();

            // Llega un evento mientras Redis esta caido: el consumidor reintenta, no lo descarta
            publicar(durante, evento("paciente_registrado", durante, 3, 1));
            Thread.sleep(3_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            reanudarRedis();
        }

        // Recuperacion automatica: vuelve el 200, el readiness y, sobre todo, NO se perdio el evento de la caida
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            assertThat(estadoVista()).isEqualTo(200);
            assertThat(readiness()).isEqualTo(200);
        });
        await().atMost(Duration.ofSeconds(60)).until(() -> total() == 2);
        client.get().uri("/asistente/estado-urgencias").exchange().expectBody()
                .jsonPath("$.porNivel.CRITICO").isEqualTo(1)
                .jsonPath("$.porNivel.URGENTE_2").isEqualTo(1);
    }
}
