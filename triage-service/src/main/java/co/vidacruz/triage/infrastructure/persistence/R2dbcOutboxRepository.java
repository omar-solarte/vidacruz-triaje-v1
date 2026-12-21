package co.vidacruz.triage.infrastructure.persistence;

import co.vidacruz.triage.application.EventoTriaje;
import co.vidacruz.triage.application.OutboxRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

@Repository
public class R2dbcOutboxRepository implements OutboxRepository {

    private final DatabaseClient db;
    private final ObjectMapper mapper;

    public R2dbcOutboxRepository(DatabaseClient db, ObjectMapper mapper) {
        this.db = db;
        this.mapper = mapper;
    }

    @Override
    public Mono<Void> guardar(EventoTriaje evento) {
        return Mono.fromCallable(() -> mapper.writeValueAsString(evento))
                .onErrorMap(JsonProcessingException.class, e -> new IllegalStateException("No se pudo serializar el evento", e))
                .flatMap(json -> db.sql("""
                                INSERT INTO outbox_event (event_id, paciente_id, event_type, payload)
                                VALUES (:eid, :pid, :tipo, CAST(:payload AS jsonb))""")
                        .bind("eid", evento.eventId())
                        .bind("pid", evento.pacienteId())
                        .bind("tipo", evento.eventType())
                        .bind("payload", json)
                        .fetch().rowsUpdated())
                .then();
    }
}
