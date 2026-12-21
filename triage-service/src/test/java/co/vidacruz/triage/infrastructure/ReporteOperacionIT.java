package co.vidacruz.triage.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** RF-05: valores esperados calculados a mano sobre un conjunto controlado (rango del anio 2020, aislado del resto). */
class ReporteOperacionIT extends AbstractIT {

    private static final Instant H10 = Instant.parse("2020-03-02T10:00:00Z");

    @BeforeEach
    void datos() {
        db.sql("DELETE FROM paciente WHERE fecha_registro < '2021-01-01'").fetch().rowsUpdated().block();
        // Hora 10: esperas 1..10 min con niveles 1,1,1,2,2,3,3,4,4,5 + 2 altas directas (sin consulta)
        int[] niveles = {1, 1, 1, 2, 2, 3, 3, 4, 4, 5};
        for (int i = 0; i < 10; i++) {
            insertar(H10.plusSeconds(60L * i), niveles[i], 60L * (i + 1));
        }
        insertar(H10.plusSeconds(700), 4, null);
        insertar(H10.plusSeconds(800), 5, null);
        // Hora 11: vacia. Hora 12: un solo paciente con 7 min
        insertar(Instant.parse("2020-03-02T12:30:00Z"), 2, 420L);
    }

    private void insertar(Instant registro, int nivel, Long esperaSegundos) {
        Instant consulta = esperaSegundos == null ? null : registro.plusSeconds(esperaSegundos);
        var spec = db.sql("""
                INSERT INTO paciente (id, nombre_completo, edad, frecuencia_cardiaca, presion_sistolica, presion_diastolica,
                  spo2, temperatura, dolor, gcs, queja_principal, nivel, sla_minutos, estado, escalado, fecha_registro,
                  sla_vence_en, fecha_primera_consulta, fecha_estado_actual, version)
                VALUES (:id, 'Reporte Test', 30, 80, 120, 80, 98, 36.5, 1, 15, 'x', :nivel, 60, :estado, FALSE, :reg,
                  :reg, :consulta, :reg, 1)""")
                .bind("id", UUID.randomUUID()).bind("nivel", (short) nivel)
                .bind("estado", consulta == null ? "ALTA" : "EN_CONSULTA")
                .bind("reg", OffsetDateTime.ofInstant(registro, ZoneOffset.UTC));
        spec = consulta == null ? spec.bindNull("consulta", OffsetDateTime.class)
                : spec.bind("consulta", OffsetDateTime.ofInstant(consulta, ZoneOffset.UTC));
        spec.fetch().rowsUpdated().block();
    }

    @Test
    void agrupaPorHoraConConteosPromedioYP95() {
        client.get().uri("/triage/reportes/operacion?desde=2020-03-02T10:00:00Z&hasta=2020-03-02T13:00:00Z").exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.horas.length()").isEqualTo(3)
                // 10:00 -> 12 registrados; por nivel 3/2/2/3/2; espera prom (1..10)=5.5; p95 nearest-rank = 10
                .jsonPath("$.horas[0].hora").isEqualTo("2020-03-02T10:00:00Z")
                .jsonPath("$.horas[0].totalRegistrados").isEqualTo(12)
                .jsonPath("$.horas[0].porNivel.CRITICO").isEqualTo(3)
                .jsonPath("$.horas[0].porNivel.URGENTE").isEqualTo(2)
                .jsonPath("$.horas[0].porNivel.URGENTE_2").isEqualTo(2)
                .jsonPath("$.horas[0].porNivel.NO_URGENTE").isEqualTo(3)
                .jsonPath("$.horas[0].porNivel.NO_URGENTE_2").isEqualTo(2)
                .jsonPath("$.horas[0].esperaPromedioMin").isEqualTo(5.5)
                .jsonPath("$.horas[0].esperaP95Min").isEqualTo(10.0)
                // 11:00 -> hora sin pacientes pero presente
                .jsonPath("$.horas[1].hora").isEqualTo("2020-03-02T11:00:00Z")
                .jsonPath("$.horas[1].totalRegistrados").isEqualTo(0)
                .jsonPath("$.horas[1].esperaPromedioMin").isEmpty()
                .jsonPath("$.horas[1].esperaP95Min").isEmpty()
                // 12:00 -> un paciente de 7 min
                .jsonPath("$.horas[2].totalRegistrados").isEqualTo(1)
                .jsonPath("$.horas[2].esperaPromedioMin").isEqualTo(7.0)
                .jsonPath("$.horas[2].esperaP95Min").isEqualTo(7.0);
    }

    @Test
    void rangoInvalidoOExcesivoEs400() {
        client.get().uri("/triage/reportes/operacion?desde=2020-03-02T13:00:00Z&hasta=2020-03-02T10:00:00Z").exchange()
                .expectStatus().isBadRequest();
        client.get().uri("/triage/reportes/operacion?desde=2020-01-01T00:00:00Z&hasta=2020-06-01T00:00:00Z").exchange()
                .expectStatus().isBadRequest();
        client.get().uri("/triage/reportes/operacion?desde=ayer&hasta=hoy").exchange().expectStatus().isBadRequest();
        client.get().uri("/triage/reportes/operacion").exchange().expectStatus().isBadRequest();
    }

    @Test
    void rangoSinDatosDevuelveHorasVacias() {
        client.get().uri("/triage/reportes/operacion?desde=2019-01-01T00:00:00Z&hasta=2019-01-01T02:00:00Z").exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.horas.length()").isEqualTo(2)
                .jsonPath("$.horas[0].totalRegistrados").isEqualTo(0);
        assertThat(BigDecimal.ZERO).isZero();
    }
}
