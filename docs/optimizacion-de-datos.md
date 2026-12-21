# Modelo de datos e índices: por qué existen y cuánto aportan

Esquema real: [`V1__esquema_triage.sql`](../triage-service/src/main/resources/db/migration/V1__esquema_triage.sql).
Diseño: sección 4 de [`01-arquitectura.md`](01-arquitectura.md). Medición reproducible: [`sql/explain-indices.sql`](sql/explain-indices.sql).

## Cómo se midió
Esquema aparte (`explain_demo`) con copias de las tablas y **300 000 pacientes** repartidos en 30 días (98 % `ALTA`, 1 %
`EN_CONSULTA`, 1 % `REGISTRADO` con 50 SLA ya vencidos), 597 000 filas de auditoría y 300 000 de outbox (20 pendientes).
PostgreSQL 16 en Docker, `EXPLAIN (ANALYZE, BUFFERS)`, comparando contra el mismo plan con los índices desactivados
(`enable_indexscan/bitmapscan/indexonlyscan = off`). Es una máquina de desarrollo: valen las **proporciones**, no los milisegundos absolutos.

## Índices

| Índice | Consulta que sirve | Con índice | Sin índice | Tamaño | Por qué así |
|---|---|---|---|---|---|
| `idx_paciente_sla_pendiente` (parcial: `estado='REGISTRADO' AND NOT escalado`) | Monitor SLA: `... sla_vence_en <= :ahora ORDER BY sla_vence_en LIMIT n` | **0,69 ms** | 32 ms (seq scan paralelo, 4 390 bloques) | **48 kB** | Solo indexa los pacientes que aún pueden escalar (~1 %); el índice no crece con el histórico y el orden ya viene dado |
| `idx_outbox_pendientes` (parcial: `published_at IS NULL`) | Relay: `ORDER BY seq LIMIT n` de eventos sin publicar | **0,04 ms** | 20 ms | **16 kB** | Los eventos publicados salen del índice; el relay lee siempre unas pocas filas |
| `idx_auditoria_paciente (paciente_id, id)` | Historial de un paciente en orden | **0,08 ms** (Index Scan) | no medido | 31 MB | Compuesto: filtra y ordena sin paso de sort |
| `idx_paciente_fecha_registro` | Reporte RF-05 por rango de fechas | 47 ms para 24 h (10 043 filas, Index Scan) | — | 12 MB | Acota el rango antes de las window functions |
| `event_id UNIQUE` (outbox) | Idempotencia del evento | — | — | 11 MB | Garantiza un solo registro por evento |

Los dos índices parciales son los que sostienen el rendimiento a largo plazo: pesan KB aunque las tablas tengan cientos de miles de filas.

## Reporte de operación (RF-05)

| Rango | Filas leídas | Tiempo | Plan |
|---|---|---|---|
| 24 horas | 10 043 | **47 ms** | Index Scan + sort en memoria (933 kB) |
| 30 días | 300 000 | **1,29 s** | Seq Scan + sort **a disco** (12 MB, `work_mem` por defecto de 4 MB) |

* La API limita el rango a **31 días** (`ReporteService.RANGO_MAXIMO`), lo que acota el peor caso.
* Con 300 k pacientes en un mes (≈ 10 000/día) el peor caso ya es ~1,3 s. Para volúmenes mayores, opciones en orden de esfuerzo:
  subir `work_mem` de esa consulta, índice `(fecha_registro) INCLUDE (nivel, fecha_primera_consulta)` para un Index Only Scan,
  o una tabla de agregados por hora mantenida por el propio servicio. No se aplicaron por no haber un requisito de volumen.

## Mantenimiento de datos
* **Outbox:** los eventos publicados se purgan pasados 7 días (`OutboxRelay.purgarPublicados`); la tabla no crece sin límite.
* **Auditoría:** append-only por trigger (RN-04), crece siempre. Para producción: particionado por mes en `ocurrido_en` y archivado.
* **Paciente:** `version` para control optimista; las restricciones `CHECK` rechazan rangos fisiológicamente imposibles desde la base.

## Límites de esta medición
Un solo nodo local, datos sintéticos con distribución uniforme, caché caliente, sin concurrencia. No sustituye una prueba de carga.
