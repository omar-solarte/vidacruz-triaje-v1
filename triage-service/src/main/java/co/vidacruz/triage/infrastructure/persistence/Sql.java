package co.vidacruz.triage.infrastructure.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.r2dbc.core.DatabaseClient.GenericExecuteSpec;

/** Utilidades de binding para R2DBC (nulls tipados e Instant -> timestamptz). */
final class Sql {
    private Sql() {
    }

    static OffsetDateTime odt(Instant i) {
        return i == null ? null : OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    static Instant instant(OffsetDateTime o) {
        return o == null ? null : o.toInstant();
    }

    static GenericExecuteSpec bind(GenericExecuteSpec spec, String nombre, Object valor, Class<?> tipo) {
        return valor == null ? spec.bindNull(nombre, tipo) : spec.bind(nombre, valor);
    }
}
