# ADR-002 · Formato y contrato de los eventos Kafka

* **Estado:** Aceptada

## Contexto
Un único topic `triaje.eventos` transporta `paciente_registrado`, `paciente_en_consulta`, `paciente_escalado`,
`paciente_alta`. El formato es libre pero debe documentarse.

## Decisión
1. **JSON UTF-8** con *envelope* común: `eventId`, `eventType`, `schemaVersion`, `occurredAt`, `correlationId`,
   `pacienteId`, `version`, `payload`. Esquema formal en `docs/contracts/evento-triaje.schema.json`.
2. **Clave de mensaje = `pacienteId`** ⇒ todos los eventos de un paciente caen en la misma partición y se consumen
   en orden. 6 particiones.
3. **`eventId` (UUID)** para deduplicar; **`version`** monótona por paciente para detectar desorden.
4. **Evolución compatible**: solo se *añaden* campos opcionales; consumidores *tolerant reader*
   (`FAIL_ON_UNKNOWN_PROPERTIES=false`). Cambio incompatible ⇒ `schemaVersion` + 2.
5. **Sin librería compartida** de DTOs entre servicios: cada consumidor declara su propia vista del contrato.
6. **Sin PII**: no se incluyen nombre ni signos vitales (ver ADR-006).

## Alternativas
| Opción | Veredicto |
|---|---|
| Avro + Schema Registry | Mejor para gobernanza a gran escala, pero añade un componente (registry) y generación de código; para 4 eventos y 3 servicios el coste supera el beneficio. Camino de evolución claro: el envelope ya está estructurado como un esquema |
| Protobuf | Ídem; menos legible al depurar con `kcat` |
| Un topic por tipo de evento | Pierde orden entre tipos del mismo paciente (registro → alta). Lo exige además el reto (un topic) |
| Módulo Maven compartido con DTOs | Acopla despliegues y versiones (monolito distribuido) |

## Consecuencias
(+) Legible, depurable, sin infraestructura extra. (−) Sin validación de esquema en el broker: se compensa con
el test de contrato (`EventoContratoTest`) que valida los mensajes del productor contra el JSON Schema.
