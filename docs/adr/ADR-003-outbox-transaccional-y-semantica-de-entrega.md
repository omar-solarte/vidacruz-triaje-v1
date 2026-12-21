# ADR-003 · Transactional Outbox y semántica *at-least-once* idempotente

* **Estado:** Aceptada

## Contexto
Cada cambio de estado debe (1) persistirse, (2) auditarse y (3) publicarse en Kafka. Escribir en PostgreSQL y en
Kafka son dos sistemas: *dual-write*. Si publicamos antes del commit y este falla, hay un evento fantasma; si
publicamos después y el proceso muere, se pierde el evento y la vista del asistente y las alertas quedan mal.
Además, "triage nunca debe depender de la disponibilidad" de otros componentes.

## Opciones
| Opción | Veredicto |
|---|---|
| Publicar directamente tras el `INSERT` | Pierde eventos ante caída entre ambos pasos; el registro fallaría si Kafka está caído. Descartada |
| Transacciones Kafka + XA/2PC | No soportado de forma práctica con R2DBC; complejidad alta |
| CDC (Debezium) sobre la tabla outbox | Más robusto a gran escala, pero añade Kafka Connect + Debezium al despliegue. Es la evolución natural |
| **Outbox + relay reactivo (elegida)** | Una sola transacción local; sin componentes extra |

## Decisión
* `INSERT paciente/UPDATE` + `INSERT auditoria_clinica` + `INSERT outbox_event` en **una transacción R2DBC**.
* `OutboxRelay` (`Flux.interval` + `reactor-kafka`): cada tick, dentro de una transacción toma
  `pg_try_advisory_xact_lock` (un único relay activo ⇒ orden global por `seq`), lee un lote pendiente
  ordenado, publica con `KafkaSender` esperando *ack* y marca `published_at`.
* Garantía: **at-least-once** hacia Kafka (si cae entre el ack y el `UPDATE`, se republica). Los consumidores
  son **idempotentes**: Redis con `SADD/SREM`; alertas con `SET NX eventId`.
* `acks=all`, `enable.idempotence=true`, `max.in.flight=1` (orden por partición ante reintentos).
* Gauge `triage_outbox_pendientes` para alertar si el relay se atasca.

## Consecuencias
(+) El registro no depende de Kafka; (+) cero pérdida de eventos; (+) orden por paciente.
(−) Latencia añadida ≈ `relay-interval` (500 ms por defecto); (−) el relay mantiene una transacción abierta
durante el envío del lote (lote acotado a 100, `delivery.timeout` acotado).
(−) Tabla outbox crece: job de purga de publicados > 7 días (configurable).
