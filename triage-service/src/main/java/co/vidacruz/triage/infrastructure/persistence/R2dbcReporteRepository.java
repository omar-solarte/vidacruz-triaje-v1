package co.vidacruz.triage.infrastructure.persistence;

import co.vidacruz.triage.application.ReporteOperacion;
import co.vidacruz.triage.application.ReporteRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

/** RF-05. Todo el calculo estadistico ocurre en SQL (ADR-007); la app solo mapea filas. */
@Repository
public class R2dbcReporteRepository implements ReporteRepository {

    static final String SQL = """
            WITH horas AS (
              SELECT generate_series(date_trunc('hour', CAST(:desde AS timestamptz), 'UTC'),
                                     date_trunc('hour', CAST(:hasta AS timestamptz) - interval '1 microsecond', 'UTC'),
                                     interval '1 hour') AS hora
            ),
            base AS (
              SELECT date_trunc('hour', p.fecha_registro, 'UTC') AS hora,
                     p.nivel,
                     EXTRACT(EPOCH FROM (p.fecha_primera_consulta - p.fecha_registro)) / 60.0 AS espera_min
              FROM paciente p
              WHERE p.fecha_registro >= :desde AND p.fecha_registro < :hasta
            ),
            ranked AS (
              SELECT b.*,
                     ROW_NUMBER() OVER (PARTITION BY b.hora ORDER BY b.espera_min) AS rn,
                     COUNT(b.espera_min) OVER (PARTITION BY b.hora)               AS n_espera
              FROM base b
            )
            SELECT h.hora,
                   COUNT(r.nivel)                                   AS total,
                   COUNT(r.nivel) FILTER (WHERE r.nivel = 1)        AS n1,
                   COUNT(r.nivel) FILTER (WHERE r.nivel = 2)        AS n2,
                   COUNT(r.nivel) FILTER (WHERE r.nivel = 3)        AS n3,
                   COUNT(r.nivel) FILTER (WHERE r.nivel = 4)        AS n4,
                   COUNT(r.nivel) FILTER (WHERE r.nivel = 5)        AS n5,
                   AVG(r.espera_min)                                AS espera_promedio_min,
                   MIN(r.espera_min) FILTER (WHERE r.espera_min IS NOT NULL
                                              AND r.rn >= CEIL(0.95 * r.n_espera)) AS espera_p95_min
            FROM horas h
            LEFT JOIN ranked r ON r.hora = h.hora
            GROUP BY h.hora
            ORDER BY h.hora""";

    private final DatabaseClient db;

    public R2dbcReporteRepository(DatabaseClient db) {
        this.db = db;
    }

    @Override
    public Mono<ReporteOperacion> operacionPorHora(Instant desde, Instant hasta) {
        return db.sql(SQL)
                .bind("desde", Sql.odt(desde))
                .bind("hasta", Sql.odt(hasta))
                .map((row, md) -> {
                    Map<String, Long> porNivel = new LinkedHashMap<>();
                    porNivel.put("CRITICO", row.get("n1", Long.class));
                    porNivel.put("URGENTE", row.get("n2", Long.class));
                    porNivel.put("URGENTE_2", row.get("n3", Long.class));
                    porNivel.put("NO_URGENTE", row.get("n4", Long.class));
                    porNivel.put("NO_URGENTE_2", row.get("n5", Long.class));
                    return new ReporteOperacion.Hora(
                            Sql.instant(row.get("hora", OffsetDateTime.class)),
                            row.get("total", Long.class),
                            porNivel,
                            redondear(row.get("espera_promedio_min", Number.class)),
                            redondear(row.get("espera_p95_min", Number.class)));
                })
                .all()
                .collectList()
                .map(horas -> new ReporteOperacion(desde, hasta, horas));
    }

    private static Double redondear(Number n) {
        return n == null ? null : Math.round(n.doubleValue() * 100.0) / 100.0;
    }
}
