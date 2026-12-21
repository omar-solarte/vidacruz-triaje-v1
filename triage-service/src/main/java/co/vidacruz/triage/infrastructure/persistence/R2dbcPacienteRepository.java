package co.vidacruz.triage.infrastructure.persistence;

import co.vidacruz.triage.application.PacienteRepository;
import co.vidacruz.triage.domain.EstadoClinico;
import co.vidacruz.triage.domain.NivelTriage;
import co.vidacruz.triage.domain.Paciente;
import co.vidacruz.triage.domain.SignosVitales;
import io.r2dbc.spi.Row;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class R2dbcPacienteRepository implements PacienteRepository {

    private static final String COLUMNAS = """
            id, nombre_completo, edad, frecuencia_cardiaca, presion_sistolica, presion_diastolica, spo2,
            temperatura, dolor, gcs, queja_principal, nivel, sla_minutos, estado, escalado, fecha_registro,
            sla_vence_en, fecha_primera_consulta, fecha_escalamiento, fecha_alta, fecha_estado_actual, version""";

    private final DatabaseClient db;

    public R2dbcPacienteRepository(DatabaseClient db) {
        this.db = db;
    }

    @Override
    public Mono<Paciente> insertar(Paciente p) {
        return db.sql("""
                        INSERT INTO paciente (id, nombre_completo, edad, frecuencia_cardiaca, presion_sistolica,
                          presion_diastolica, spo2, temperatura, dolor, gcs, queja_principal, nivel, sla_minutos,
                          estado, escalado, fecha_registro, sla_vence_en, fecha_estado_actual, version)
                        VALUES (:id, :nombre, :edad, :fc, :pas, :pad, :spo2, :temp, :dolor, :gcs, :queja, :nivel,
                          :sla, :estado, FALSE, :registro, :vence, :registro, :version)
                        RETURNING\s""" + COLUMNAS)
                .bind("id", p.id())
                .bind("nombre", p.nombreCompleto())
                .bind("edad", p.edad())
                .bind("fc", p.signos().frecuenciaCardiaca())
                .bind("pas", p.signos().presionSistolica())
                .bind("pad", p.signos().presionDiastolica())
                .bind("spo2", p.signos().spo2())
                .bind("temp", BigDecimal.valueOf(p.signos().temperatura()))
                .bind("dolor", p.signos().dolor())
                .bind("gcs", p.signos().gcs())
                .bind("queja", p.quejaPrincipal())
                .bind("nivel", (short) p.nivel().numero())
                .bind("sla", p.slaMinutos())
                .bind("estado", p.estado().name())
                .bind("registro", Sql.odt(p.fechaRegistro()))
                .bind("vence", Sql.odt(p.slaVenceEn()))
                .bind("version", p.version())
                .map((row, md) -> mapear(row))
                .one();
    }

    @Override
    public Mono<Paciente> buscarPorId(UUID id) {
        return db.sql("SELECT " + COLUMNAS + " FROM paciente WHERE id = :id")
                .bind("id", id)
                .map((row, md) -> mapear(row))
                .one();
    }

    @Override
    public Mono<Paciente> cambiarEstado(UUID id, EstadoClinico anterior, EstadoClinico nuevo, Instant ahora) {
        return db.sql("""
                        UPDATE paciente SET
                          estado = :nuevo,
                          fecha_estado_actual = :ahora,
                          version = version + 1,
                          fecha_primera_consulta = CASE WHEN :nuevo = 'EN_CONSULTA' AND fecha_primera_consulta IS NULL
                                                        THEN :ahora ELSE fecha_primera_consulta END,
                          fecha_alta = CASE WHEN :nuevo = 'ALTA' THEN :ahora ELSE fecha_alta END
                        WHERE id = :id AND estado = :anterior
                        RETURNING\s""" + COLUMNAS)
                .bind("id", id)
                .bind("anterior", anterior.name())
                .bind("nuevo", nuevo.name())
                .bind("ahora", Sql.odt(ahora))
                .map((row, md) -> mapear(row))
                .one();
    }

    @Override
    public Mono<Paciente> escalar(UUID id, Instant ahora) {
        // RN-03: la condicion del UPDATE garantiza una sola escalada y nunca en EN_CONSULTA/ALTA
        return db.sql("""
                        UPDATE paciente SET escalado = TRUE, fecha_escalamiento = :ahora, version = version + 1
                        WHERE id = :id AND estado = 'REGISTRADO' AND escalado = FALSE
                        RETURNING\s""" + COLUMNAS)
                .bind("id", id)
                .bind("ahora", Sql.odt(ahora))
                .map((row, md) -> mapear(row))
                .one();
    }

    @Override
    public Flux<UUID> idsConSlaVencido(Instant ahora, int limite) {
        return db.sql("""
                        SELECT id FROM paciente
                        WHERE estado = 'REGISTRADO' AND NOT escalado AND sla_vence_en <= :ahora
                        ORDER BY sla_vence_en
                        LIMIT :limite""")
                .bind("ahora", Sql.odt(ahora))
                .bind("limite", limite)
                .map((row, md) -> row.get("id", UUID.class))
                .all();
    }

    private static Paciente mapear(Row r) {
        SignosVitales signos = new SignosVitales(
                r.get("frecuencia_cardiaca", Integer.class),
                r.get("presion_sistolica", Integer.class),
                r.get("presion_diastolica", Integer.class),
                r.get("spo2", Integer.class),
                r.get("temperatura", BigDecimal.class).doubleValue(),
                r.get("dolor", Integer.class),
                r.get("gcs", Integer.class));
        return new Paciente(
                r.get("id", UUID.class),
                r.get("nombre_completo", String.class),
                r.get("edad", Integer.class),
                signos,
                r.get("queja_principal", String.class),
                NivelTriage.deNumero(r.get("nivel", Short.class)),
                r.get("sla_minutos", Integer.class),
                EstadoClinico.valueOf(r.get("estado", String.class)),
                Boolean.TRUE.equals(r.get("escalado", Boolean.class)),
                Sql.instant(r.get("fecha_registro", OffsetDateTime.class)),
                Sql.instant(r.get("sla_vence_en", OffsetDateTime.class)),
                Sql.instant(r.get("fecha_primera_consulta", OffsetDateTime.class)),
                Sql.instant(r.get("fecha_escalamiento", OffsetDateTime.class)),
                Sql.instant(r.get("fecha_alta", OffsetDateTime.class)),
                Sql.instant(r.get("fecha_estado_actual", OffsetDateTime.class)),
                r.get("version", Long.class));
    }
}
