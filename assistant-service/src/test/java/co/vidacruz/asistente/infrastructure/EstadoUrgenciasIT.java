package co.vidacruz.asistente.infrastructure;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** RF-04B: la vista se reconstruye consumiendo triaje.eventos (Kafka real) y persiste en Redis real. */
class EstadoUrgenciasIT extends AbstractIT {

    private long conteo(String nivel) {
        Map<?, ?> body = client.get().uri("/asistente/estado-urgencias").exchange().expectStatus().isOk()
                .returnResult(Map.class).getResponseBody().blockFirst();
        return ((Number) ((Map<?, ?>) body.get("porNivel")).get(nivel)).longValue();
    }

    private long total() {
        Map<?, ?> body = client.get().uri("/asistente/estado-urgencias").exchange()
                .returnResult(Map.class).getResponseBody().blockFirst();
        return ((Number) body.get("totalActivos")).longValue();
    }

    @Test
    void sinEventosTodosLosNivelesEnCero() {
        client.get().uri("/asistente/estado-urgencias").exchange().expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalActivos").isEqualTo(0)
                .jsonPath("$.porNivel.CRITICO").isEqualTo(0)
                .jsonPath("$.porNivel.URGENTE").isEqualTo(0)
                .jsonPath("$.porNivel.URGENTE_2").isEqualTo(0)
                .jsonPath("$.porNivel.NO_URGENTE").isEqualTo(0)
                .jsonPath("$.porNivel.NO_URGENTE_2").isEqualTo(0);
    }

    @Test
    void contabilizaActivosPorNivelYDescuentaLasAltas() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        publicar(a, evento("paciente_registrado", a, 1, 1));
        publicar(b, evento("paciente_registrado", b, 1, 1));
        publicar(c, evento("paciente_registrado", c, 3, 1));
        await().atMost(Duration.ofSeconds(30)).until(() -> total() == 3);
        client.get().uri("/asistente/estado-urgencias").exchange().expectBody()
                .jsonPath("$.porNivel.CRITICO").isEqualTo(2)
                .jsonPath("$.porNivel.URGENTE_2").isEqualTo(1)
                .jsonPath("$.actualizadoEn").isNotEmpty();

        // EN_CONSULTA y ESCALADO no cambian la cantidad de activos (solo ALTA los retira)
        publicar(a, evento("paciente_en_consulta", a, 1, 2));
        publicar(c, evento("paciente_escalado", c, 3, 2));
        publicar(a, evento("paciente_alta", a, 1, 3));
        await().atMost(Duration.ofSeconds(30)).until(() -> conteo("CRITICO") == 1);
        org.assertj.core.api.Assertions.assertThat(conteo("URGENTE_2")).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThat(total()).isEqualTo(2);
    }

    @Test
    void entregaDuplicadaNoCorrompeElConteo() {
        UUID a = UUID.randomUUID();
        String ev = evento("paciente_registrado", a, 2, 1);
        publicar(a, ev);
        publicar(a, ev);
        publicar(a, evento("paciente_registrado", a, 2, 1)); // mismo paciente, otro eventId
        UUID sentinela = UUID.randomUUID();
        publicar(sentinela, evento("paciente_registrado", sentinela, 5, 1)); // misma particion o no: esperamos su efecto
        await().atMost(Duration.ofSeconds(30)).until(() -> conteo("NO_URGENTE_2") == 1);
        org.assertj.core.api.Assertions.assertThat(conteo("URGENTE")).isEqualTo(1);

        publicar(a, evento("paciente_alta", a, 2, 2));
        publicar(a, evento("paciente_alta", a, 2, 2)); // alta duplicada
        await().atMost(Duration.ofSeconds(30)).until(() -> conteo("URGENTE") == 0);
        org.assertj.core.api.Assertions.assertThat(total()).isEqualTo(1);
    }

    @Test
    void mensajeMalformadoSeDescartaYElConsumoContinua() {
        publicarRaw("x", "esto no es json {{{");
        publicarRaw("x", "{\"eventType\":\"paciente_registrado\"}"); // sin pacienteId ni payload
        UUID ok = UUID.randomUUID();
        publicar(ok, evento("paciente_registrado", ok, 4, 1));
        await().atMost(Duration.ofSeconds(30)).until(() -> conteo("NO_URGENTE") == 1);
    }
}
