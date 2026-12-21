-- Esquema del servicio de triage (ver docs/01-arquitectura.md, seccion 4)

CREATE TABLE paciente (
    id                     UUID PRIMARY KEY,
    nombre_completo        VARCHAR(100)  NOT NULL,
    edad                   INT           NOT NULL CHECK (edad BETWEEN 0 AND 120),
    frecuencia_cardiaca    INT           NOT NULL CHECK (frecuencia_cardiaca BETWEEN 20 AND 250),
    presion_sistolica      INT           NOT NULL CHECK (presion_sistolica BETWEEN 60 AND 260),
    presion_diastolica     INT           NOT NULL CHECK (presion_diastolica BETWEEN 30 AND 160),
    spo2                   INT           NOT NULL CHECK (spo2 BETWEEN 70 AND 100),
    temperatura            NUMERIC(3, 1) NOT NULL CHECK (temperatura BETWEEN 34.0 AND 42.0),
    dolor                  INT           NOT NULL CHECK (dolor BETWEEN 0 AND 10),
    gcs                    INT           NOT NULL CHECK (gcs BETWEEN 3 AND 15),
    queja_principal        VARCHAR(300)  NOT NULL,
    nivel                  SMALLINT      NOT NULL CHECK (nivel BETWEEN 1 AND 5),
    sla_minutos            INT           NOT NULL CHECK (sla_minutos > 0),
    estado                 VARCHAR(20)   NOT NULL CHECK (estado IN ('REGISTRADO', 'EN_CONSULTA', 'ALTA')),
    escalado               BOOLEAN       NOT NULL DEFAULT FALSE,
    fecha_registro         TIMESTAMPTZ   NOT NULL,
    sla_vence_en           TIMESTAMPTZ   NOT NULL,
    fecha_primera_consulta TIMESTAMPTZ,
    fecha_escalamiento     TIMESTAMPTZ,
    fecha_alta             TIMESTAMPTZ,
    fecha_estado_actual    TIMESTAMPTZ   NOT NULL,
    version                BIGINT        NOT NULL DEFAULT 1,
    CHECK (presion_diastolica < presion_sistolica)
);

-- El monitor SLA solo mira candidatos: indice parcial pequeno y ordenado por vencimiento
CREATE INDEX idx_paciente_sla_pendiente ON paciente (sla_vence_en)
    WHERE estado = 'REGISTRADO' AND NOT escalado;
-- Reporte RF-05
CREATE INDEX idx_paciente_fecha_registro ON paciente (fecha_registro);

-- RN-04: auditoria append-only
CREATE TABLE auditoria_clinica (
    id              BIGSERIAL PRIMARY KEY,
    paciente_id     UUID        NOT NULL REFERENCES paciente (id),
    tipo_evento     VARCHAR(30) NOT NULL,
    estado_anterior VARCHAR(20),
    estado_nuevo    VARCHAR(20) NOT NULL,
    ocurrido_en     TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_auditoria_paciente ON auditoria_clinica (paciente_id, id);

CREATE FUNCTION auditoria_inmutable() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'auditoria_clinica es append-only: % no permitido (RN-04)', TG_OP;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_auditoria_inmutable
    BEFORE UPDATE OR DELETE ON auditoria_clinica
    FOR EACH ROW EXECUTE FUNCTION auditoria_inmutable();

CREATE TRIGGER trg_auditoria_sin_truncate
    BEFORE TRUNCATE ON auditoria_clinica
    FOR EACH STATEMENT EXECUTE FUNCTION auditoria_inmutable();

-- Transactional Outbox (ADR-003)
CREATE TABLE outbox_event (
    seq          BIGSERIAL PRIMARY KEY,
    event_id     UUID        NOT NULL UNIQUE,
    paciente_id  UUID        NOT NULL,
    event_type   VARCHAR(40) NOT NULL,
    payload      JSONB       NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at TIMESTAMPTZ
);
CREATE INDEX idx_outbox_pendientes ON outbox_event (seq) WHERE published_at IS NULL;
