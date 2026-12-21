package co.vidacruz.triage.infrastructure.persistence;

import co.vidacruz.triage.application.AuditoriaEntrada;
import co.vidacruz.triage.application.AuditoriaRepository;
import co.vidacruz.triage.domain.EstadoClinico;
import co.vidacruz.triage.domain.TipoEvento;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class R2dbcAuditoriaRepository implements AuditoriaRepository {

    private final DatabaseClient db;

    public R2dbcAuditoriaRepository(DatabaseClient db) {
        this.db = db;
    }

    @Override
    public Mono<Void> registrar(AuditoriaEntrada e) {
        DatabaseClient.GenericExecuteSpec spec = db.sql("""
                        INSERT INTO auditoria_clinica (paciente_id, tipo_evento, estado_anterior, estado_nuevo, ocurrido_en)
                        VALUES (:pid, :tipo, :anterior, :nuevo, :cuando)""")
                .bind("pid", e.pacienteId())
                .bind("tipo", e.tipoEvento().name())
                .bind("nuevo", e.estadoNuevo().name())
                .bind("cuando", Sql.odt(e.ocurridoEn()));
        spec = Sql.bind(spec, "anterior", e.estadoAnterior() == null ? null : e.estadoAnterior().name(), String.class);
        return spec.fetch().rowsUpdated().then();
    }

    @Override
    public Flux<AuditoriaEntrada> listarPorPaciente(UUID pacienteId) {
        return db.sql("""
                        SELECT paciente_id, tipo_evento, estado_anterior, estado_nuevo, ocurrido_en
                        FROM auditoria_clinica WHERE paciente_id = :pid ORDER BY id""")
                .bind("pid", pacienteId)
                .map((row, md) -> {
                    String anterior = row.get("estado_anterior", String.class);
                    return new AuditoriaEntrada(
                            row.get("paciente_id", UUID.class),
                            TipoEvento.valueOf(row.get("tipo_evento", String.class)),
                            anterior == null ? null : EstadoClinico.valueOf(anterior),
                            EstadoClinico.valueOf(row.get("estado_nuevo", String.class)),
                            Sql.instant(row.get("ocurrido_en", OffsetDateTime.class)));
                })
                .all();
    }
}
