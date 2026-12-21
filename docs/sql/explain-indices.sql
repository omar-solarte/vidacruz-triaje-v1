\set QUIET on
DROP SCHEMA IF EXISTS explain_demo CASCADE;
CREATE SCHEMA explain_demo;
SET search_path = explain_demo;
CREATE TABLE paciente (LIKE public.paciente INCLUDING ALL);
CREATE TABLE auditoria_clinica (LIKE public.auditoria_clinica INCLUDING ALL);
CREATE TABLE outbox_event (LIKE public.outbox_event INCLUDING ALL);
-- 300k pacientes en 30 dias: 98% ALTA, 1% EN_CONSULTA, 1% REGISTRADO (50 con SLA ya vencido)
INSERT INTO paciente
SELECT gen_random_uuid(), 'Paciente ' || g, 20 + (g % 70), 80, 120, 80, 97, 36.8, g % 10, 15, 'queja', 1 + (g % 5), 30,
       CASE WHEN g % 100 = 0 THEN 'REGISTRADO' WHEN g % 100 = 1 THEN 'EN_CONSULTA' ELSE 'ALTA' END,
       FALSE,
       now() - (g || ' seconds')::interval * 8.6,
       CASE WHEN g % 100 = 0 AND g <= 5000 THEN now() - interval '10 minutes' ELSE now() + interval '20 minutes' END,
       CASE WHEN g % 100 <> 0 THEN now() - (g || ' seconds')::interval * 8.6 + interval '12 minutes' END,
       NULL, NULL, now(), 1
FROM generate_series(1, 300000) g;
INSERT INTO auditoria_clinica (paciente_id, tipo_evento, estado_anterior, estado_nuevo, ocurrido_en)
SELECT id, 'CAMBIO_ESTADO', NULL, 'REGISTRADO', fecha_registro FROM paciente
UNION ALL SELECT id, 'CAMBIO_ESTADO', 'REGISTRADO', 'EN_CONSULTA', fecha_primera_consulta FROM paciente WHERE fecha_primera_consulta IS NOT NULL;
INSERT INTO outbox_event (event_id, paciente_id, event_type, payload, created_at, published_at)
SELECT gen_random_uuid(), id, 'paciente_registrado', '{}', fecha_registro,
       CASE WHEN row_number() OVER (ORDER BY fecha_registro DESC) > 20 THEN fecha_registro END
FROM paciente;
ANALYZE;
SELECT 'pacientes' t, count(*) FROM paciente UNION ALL SELECT 'auditoria', count(*) FROM auditoria_clinica UNION ALL SELECT 'outbox', count(*) FROM outbox_event;

\echo '=== 1. Monitor SLA (con indice parcial) ==='
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, TIMING OFF) SELECT id FROM paciente WHERE estado='REGISTRADO' AND NOT escalado AND sla_vence_en <= now() ORDER BY sla_vence_en LIMIT 100;
\echo '=== 1b. Monitor SLA SIN indices ==='
SET enable_indexscan=off; SET enable_bitmapscan=off; SET enable_indexonlyscan=off;
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, TIMING OFF) SELECT id FROM paciente WHERE estado='REGISTRADO' AND NOT escalado AND sla_vence_en <= now() ORDER BY sla_vence_en LIMIT 100;
RESET enable_indexscan; RESET enable_bitmapscan; RESET enable_indexonlyscan;

\echo '=== 2. Outbox pendientes (con indice parcial) ==='
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, TIMING OFF) SELECT seq FROM outbox_event WHERE published_at IS NULL ORDER BY seq LIMIT 50;
\echo '=== 2b. Outbox SIN indices ==='
SET enable_indexscan=off; SET enable_bitmapscan=off; SET enable_indexonlyscan=off;
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, TIMING OFF) SELECT seq FROM outbox_event WHERE published_at IS NULL ORDER BY seq LIMIT 50;
RESET enable_indexscan; RESET enable_bitmapscan; RESET enable_indexonlyscan;

\echo '=== 3. Auditoria de un paciente ==='
SELECT id AS pid FROM paciente OFFSET 150000 LIMIT 1 \gset
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, TIMING OFF) SELECT * FROM auditoria_clinica WHERE paciente_id = :'pid' ORDER BY id;

\echo '=== 4. Reporte RF-05, ultimas 24 h (con indice) ==='
PREPARE rep(timestamptz, timestamptz) AS
WITH horas AS (SELECT generate_series(date_trunc('hour', $1, 'UTC'), date_trunc('hour', $2 - interval '1 microsecond', 'UTC'), interval '1 hour') AS hora),
base AS (SELECT date_trunc('hour', p.fecha_registro, 'UTC') AS hora, p.nivel, EXTRACT(EPOCH FROM (p.fecha_primera_consulta - p.fecha_registro)) / 60.0 AS espera_min FROM paciente p WHERE p.fecha_registro >= $1 AND p.fecha_registro < $2),
ranked AS (SELECT b.*, ROW_NUMBER() OVER (PARTITION BY b.hora ORDER BY b.espera_min) AS rn, COUNT(b.espera_min) OVER (PARTITION BY b.hora) AS n_espera FROM base b)
SELECT h.hora, COUNT(r.nivel) total, AVG(r.espera_min) prom, MIN(r.espera_min) FILTER (WHERE r.espera_min IS NOT NULL AND r.rn >= CEIL(0.95 * r.n_espera)) p95
FROM horas h LEFT JOIN ranked r ON r.hora = h.hora GROUP BY h.hora ORDER BY h.hora;
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, TIMING OFF) EXECUTE rep(now() - interval '24 hours', now());
\echo '=== 4b. Reporte, 30 dias completos ==='
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, TIMING OFF) EXECUTE rep(now() - interval '30 days', now());
\echo '=== tamanos ==='
SELECT relname, pg_size_pretty(pg_relation_size(c.oid)) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='explain_demo' AND relkind='i' ORDER BY 1;
DROP SCHEMA explain_demo CASCADE;
