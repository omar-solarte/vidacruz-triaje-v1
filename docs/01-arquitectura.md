# 01 · Arquitectura

## 1. Vista de contexto y contenedores

```mermaid
flowchart LR
  subgraph Clientes
    REC[Recepción / Enfermería]
    MED[Médicos]
    EQ[Equipo médico<br/>Teams / Slack / pantallas]
  end

  subgraph "VidaCruz · Namespace K8s"
    TRI["<b>triage-service</b><br/>WebFlux · R2DBC<br/>Reglas clínicas · SLA · Auditoría"]
    ASI["<b>assistant-service</b><br/>WebFlux · Spring AI (RAG)<br/>Resilience4j · Proyección"]
    ALE["<b>alert-service</b><br/>WebFlux · reactor-kafka<br/>Webhook + SSE"]
  end

  PG[(PostgreSQL<br/>paciente · auditoria · outbox)]
  K{{"Kafka<br/>topic triaje.eventos"}}
  R[(Redis<br/>vista urgencias · dedupe)]
  LLM[["Proveedor LLM<br/>OpenAI-compatible<br/>(Azure OpenAI / OpenAI / Ollama)"]]

  REC -- "REST + X-API-Key" --> TRI
  MED -- "REST + X-API-Key" --> ASI
  TRI --> PG
  TRI -- "outbox relay (reactor-kafka)" --> K
  K -- "grupo asistente-vista-urgencias" --> ASI
  K -- "grupo alertas-medicas" --> ALE
  ASI --> R
  ALE --> R
  ASI -- "chat + embeddings<br/>CircuitBreaker + TimeLimiter" --> LLM
  ALE -- "POST webhook (retry+CB)" --> EQ
  ALE -- "SSE /alertas/stream" --> EQ
```

**Regla de dependencias entre servicios:** *solo* a través de eventos. No hay llamadas HTTP entre servicios.
`triage-service` no conoce a nadie: si Redis, el LLM, el asistente o las alertas caen, el triaje sigue
registrando, clasificando y escalando (requisito explícito del reto).

## 2. Por qué tres servicios (y no dos ni diez)

| Servicio | Responsabilidad / contexto delimitado | Perfil de fallo y escalado |
|---|---|---|
| `triage-service` | Núcleo clínico: pacientes, reglas, SLA, auditoría, reportes. Dueño de PostgreSQL | Crítico, tiene que estar siempre. Escala por tráfico de registro |
| `assistant-service` | Conocimiento: RAG sobre protocolos + vista de lectura de urgencias (CQRS read model) | Depende de un tercero (LLM) con latencia de segundos y fallos. Escala por consultas |
| `alert-service` | Notificación saliente a canales externos | Depende de webhooks externos; no debe bloquear ni al triaje ni al asistente |

La descomposición adicional (alertas) se justifica porque el RF-06 introduce una tercera razón de cambio
y de fallo (canales externos). Meterlo en `triage-service` acoplaría el núcleo crítico a Teams/SMTP;
meterlo en `assistant-service` mezclaría "conocimiento" con "notificación". Detalle en [ADR-001](adr/ADR-001-descomposicion-en-servicios.md).

## 3. Arquitectura interna (hexagonal ligera)

```
co.vidacruz.<servicio>
├── domain/          # Reglas puras, sin Spring, sin I/O. 100 % unit-testeable
├── application/     # Casos de uso (orquestan Mono/Flux) + puertos (interfaces)
└── infrastructure/  # Adaptadores: web (WebFlux), persistence (R2DBC), kafka, redis, llm, config
```

Motivo: las reglas clínicas (RN-01…RN-03) son lo más valioso y lo más peligroso de equivocar; viven en
`domain` sin dependencias, de modo que se prueban sin contenedores y no pueden "contaminarse" con detalles
de infraestructura. Los puertos (`PacienteRepository`, `EventPublisher`, `LlmGateway`, `ProtocoloRetriever`…)
permiten mockear el LLM en tests (requisito) y cambiar adaptadores (pgvector, Event Hubs…) sin tocar dominio.
No se usa *clean architecture* completa (use-case por clase, mappers por capa) porque con este tamaño sería ceremonia.

## 4. Triage: modelo de datos

```mermaid
erDiagram
  PACIENTE ||--o{ AUDITORIA_CLINICA : "genera"
  PACIENTE ||--o{ OUTBOX_EVENT : "emite"
  PACIENTE {
    uuid id PK
    text nombre
    int edad
    int fc
    int pas
    int pad
    int spo2
    numeric temperatura
    int dolor
    int gcs
    text queja_principal
    smallint nivel "1..5"
    int sla_minutos "congelado al registrar"
    text estado "REGISTRADO|EN_CONSULTA|ALTA"
    bool escalado "flag persistente"
    timestamptz fecha_registro
    timestamptz sla_vence_en "indexado (parcial)"
    timestamptz fecha_primera_consulta
    timestamptz fecha_escalamiento
    timestamptz fecha_alta
    timestamptz fecha_estado_actual
    bigint version "secuencia por paciente"
  }
  AUDITORIA_CLINICA {
    bigserial id PK
    uuid paciente_id FK
    text tipo_evento
    text estado_anterior
    text estado_nuevo
    timestamptz ocurrido_en
  }
  OUTBOX_EVENT {
    bigserial seq PK "orden total"
    uuid event_id UK
    uuid paciente_id
    text event_type
    jsonb payload
    timestamptz created_at
    timestamptz published_at "NULL = pendiente"
  }
```

* `auditoria_clinica` es **append-only**: un trigger `BEFORE UPDATE OR DELETE` lanza excepción (RN-04). La API
  no expone borrado y, además, la BD lo impide aunque alguien con acceso SQL de la aplicación lo intente.
* `sla_minutos`/`sla_vence_en` se **congelan al registrar**: cambiar la configuración de SLA no reescribe la
  historia ni mueve a pacientes ya en espera.
* Índice parcial `WHERE estado='REGISTRADO' AND NOT escalado` sobre `sla_vence_en`: el monitor SLA lee solo
  los candidatos, no la tabla completa.

## 5. Flujos principales

### 5.1 Registro (RF-01) — consistencia sin 2PC

```mermaid
sequenceDiagram
  autonumber
  participant C as Cliente
  participant API as PacienteController
  participant UC as RegistrarPaciente
  participant DB as PostgreSQL
  participant RL as OutboxRelay
  participant K as Kafka

  C->>API: POST /triage/pacientes
  API->>API: Validación (400 con campo inválido)
  API->>UC: comando
  UC->>UC: ClasificadorTriage.clasificar() (puro)
  rect rgb(235,245,255)
  note over UC,DB: UNA transacción R2DBC
  UC->>DB: INSERT paciente
  UC->>DB: INSERT auditoria_clinica (REGISTRO)
  UC->>DB: INSERT outbox_event (paciente_registrado)
  end
  UC-->>C: 201 {id, nivel, slaMinutos, estado, fechaRegistro}
  loop cada relay-interval
    RL->>DB: pg_try_advisory_xact_lock + SELECT pendientes ORDER BY seq
    RL->>K: send (key=pacienteId) con ack
    RL->>DB: UPDATE published_at
  end
```

El evento solo existe si el paciente existe y viceversa (*dual-write problem* resuelto con **Transactional
Outbox**, [ADR-003](adr/ADR-003-outbox-transaccional-y-semantica-de-entrega.md)). Si Kafka está caído, el
registro funciona igual y los eventos se acumulan en `outbox_event`; al volver Kafka se publican en orden.

### 5.2 Escalamiento SLA (RF-03, RN-03)

```mermaid
sequenceDiagram
  participant T as SlaMonitor (Flux.interval)
  participant DB as PostgreSQL
  T->>DB: SELECT id … WHERE estado='REGISTRADO' AND NOT escalado AND sla_vence_en <= now() ORDER BY sla_vence_en LIMIT n
  loop por candidato (concatMap, 1 transacción c/u)
    T->>DB: UPDATE paciente SET escalado=true … WHERE id=? AND estado='REGISTRADO' AND NOT escalado
    alt filas afectadas = 1
      T->>DB: INSERT auditoria (PACIENTE_ESCALADO) + INSERT outbox (paciente_escalado)
    else 0 filas (ya escalado / entró a consulta / alta)
      T->>T: no-op (idempotente)
    end
  end
```

La idempotencia **no depende de memoria ni de que haya una sola réplica** (no hace falta *leader election* ni
`SKIP LOCKED`): la garantiza la condición del `UPDATE`. Dos réplicas del monitor, o un `PATCH` a `EN_CONSULTA` concurrente, no pueden producir doble
escalamiento ni escalar a quien ya está en consulta/alta (RN-03).

### 5.3 Consulta RAG con anti-alucinación (RF-04A, RN-05)

```mermaid
flowchart TD
  Q[POST /asistente/consulta] --> V{Validar pregunta<br/>3–500 chars}
  V -- inválida --> E400[400]
  V --> EMB["Embedding de la pregunta<br/>(CircuitBreaker + TimeLimiter)"]
  EMB -- "proveedor caído / circuito abierto" --> E503["503 modo degradado<br/>(ProblemDetail claro)"]
  EMB --> RET["Búsqueda top-K en vector store<br/>umbral de similitud mínimo"]
  RET -- "0 fragmentos ≥ umbral" --> NOP["200 · aviso 'no existe protocolo'<br/>fuentes=[] · <b>SIN llamar al LLM</b>"]
  RET --> GEN["LLM · temperatura 0 · prompt cerrado<br/>salida JSON: respuesta + ids de fragmentos usados"]
  GEN -- "caído / timeout" --> E503
  GEN --> VAL{"Validador de citas<br/>(≥1 id, todos ∈ recuperados ∩ corpus)"}
  VAL -- "LLM dice sinProtocolo / JSON inválido / cita inexistente" --> NOP
  VAL -- ok --> OK["200 · respuesta + fuentes<br/>(protocolo, sección) tomadas del corpus, no del LLM"]
```

Cuatro capas independientes (ver [ADR-004](adr/ADR-004-rag-anti-alucinacion.md)): (1) *gate* determinista por
umbral antes de gastar un token, (2) prompt cerrado + temperatura 0, (3) citas por **id de fragmento**
validadas contra lo recuperado, (4) las `fuentes` de la respuesta se construyen desde los metadatos del corpus.

### 5.4 Vista de urgencias (RF-04B) — CQRS read model

`assistant-service` consume `triaje.eventos` y mantiene en Redis un **set por nivel**
(`urgencias:activos:{1..5}`, miembros = `pacienteId`):

| Evento | Operación Redis |
|---|---|
| `paciente_registrado` | `SADD urgencias:activos:{nivel} id` |
| `paciente_alta` | `SREM urgencias:activos:{nivel} id` |
| `paciente_en_consulta`, `paciente_escalado` | sin cambio de membresía (solo actualiza `ultimo-evento`) |

`SADD`/`SREM` son idempotentes ⇒ la entrega *at-least-once* de Kafka y los reintentos no corrompen el conteo;
el orden por paciente lo garantiza la clave de partición (`pacienteId`). `GET /asistente/estado-urgencias` =
5 × `SCARD`. Una réplica nueva (grupo nuevo, `earliest`) reconstruye la vista desde el log.

## 6. Contrato de eventos

Topic `triaje.eventos` · 6 particiones · clave = `pacienteId` · JSON UTF-8 · cabecera `eventType`.
Esquema completo en [`contracts/evento-triaje.schema.json`](contracts/evento-triaje.schema.json).

```json
{
  "eventId": "0c1e7d0a-…",          // UUID: clave de deduplicación
  "eventType": "paciente_escalado", // paciente_registrado | paciente_en_consulta | paciente_escalado | paciente_alta
  "schemaVersion": 1,
  "occurredAt": "2026-10-29T14:03:11.482Z",
  "correlationId": "4bf92f3577b34da6a3ce929d0e0e4736",   // traceId
  "pacienteId": "7b0c…",
  "version": 3,                     // secuencia por paciente (detecta desorden/duplicados)
  "payload": {
    "nivel": "CRITICO", "nivelNumero": 1,
    "estadoAnterior": "REGISTRADO", "estadoNuevo": "REGISTRADO",
    "slaMinutos": 5, "minutosEnEspera": 7
  }
}
```

Cada servicio consumidor mantiene **su propio DTO** (lector tolerante: ignora campos desconocidos). No hay
librería compartida de eventos para no crear un monolito distribuido ([ADR-002](adr/ADR-002-formato-y-contrato-de-eventos.md)).

## 7. Resiliencia

| Dependencia | Mecanismo | Comportamiento |
|---|---|---|
| LLM (chat + embeddings) | `CircuitBreaker` (ventana 10, 50 % fallos, abierto 30 s) + `TimeLimiter` (15 s) | Fallback → 503 `application/problem+json`: *"Asistente clínico en modo degradado…"*; `/estado-urgencias` sigue funcionando |
| Kafka (productor) | Outbox + reintento del relay con backoff | Triage no se entera; eventos pendientes se publican al recuperarse |
| Kafka (consumidor) | `ack` manual tras procesar, reintento exponencial ante fallo transitorio, mensajes malformados se descartan con métrica y log | No se pierde ni se duplica el efecto (idempotente) |
| Redis | Reintento exponencial en consumidor; readiness de `assistant-service` lo incluye | `/estado-urgencias` → 503 si Redis no está |
| Webhook de alertas | `Retry` exponencial + `CircuitBreaker`; el evento no se ackea hasta entregarse o agotar reintentos (se registra y pasa a log de fallos) | SSE y log siguen operando |
| PostgreSQL | Pool R2DBC con `max-acquire-time`; readiness DOWN | Pod sale de balanceo, no se reinicia |

**Backpressure:** el relay y los consumidores usan `concatMap`/`limitRate` (prefetch acotado), el monitor SLA
procesa lotes (`LIMIT`) con `concatMap` (concurrencia 1 por réplica), el SSE usa `onBackpressureBuffer` acotado
con descarte del más antiguo, y el producer espera *ack* por lote.

## 8. Observabilidad

* **Probes**: `/actuator/health/liveness` y `/readiness`. Readiness de triage = BD (no Kafka). Readiness de asistente = Redis (no el LLM).
* **Métricas Micrometer → Prometheus** (`/actuator/prometheus`):
  `triage_clasificacion_total{nivel}`, `triage_escalamientos_total`, `triage_outbox_pendientes`,
  `asistente_llm_latencia_seconds{operacion,resultado}`, `asistente_rag_total{resultado}`,
  `alertas_entregadas_total{canal,resultado}`, más métricas `resilience4j_circuitbreaker_*`.
* **Logs**: JSON estructurado (formato ECS nativo de Spring Boot 3.5) con `traceId`/`spanId`.
* **Trazas**: Micrometer Tracing + puente OpenTelemetry; export OTLP activable por variable
  `OTEL_EXPORTER_OTLP_ENDPOINT` (bonus). `correlationId` viaja dentro del evento Kafka.

## 9. Seguridad

* `X-API-Key` en todos los endpoints de negocio (Spring Security WebFlux); claves **solo por variable de
  entorno**, comparadas en tiempo constante; actuator de probes/prometheus abierto solo a nivel de red del clúster.
* Validación estricta de entrada (Bean Validation + reglas cruzadas); tamaño máximo de body; `ProblemDetail`
  sin trazas internas.
* Prompt-injection: la pregunta del médico va delimitada y marcada como dato no confiable; aun si el
  LLM obedeciera una instrucción maliciosa, el validador de citas y el corpus cerrado limitan el daño.
* Contenedores: usuario no root, sistema de archivos de solo lectura, sin `latest`, límites de recursos.
* PII: eventos y alertas sin nombre ni signos vitales.

## 10. Despliegue

`docker-compose` (local, un comando) y manifests Kustomize para AKS con Azure Database for PostgreSQL,
Azure Cache for Redis y Event Hubs (endpoint Kafka) / Kafka gestionado. Ver
[`despliegue-azure.md`](despliegue-azure.md) y [ADR-009](adr/ADR-009-plataforma-de-despliegue-azure.md).

**Despliegue de demostración (URL pública sin costo real):** los mismos manifests en un AKS de 1 nodo (overlay `demo`, IaC en `deploy/azure/main-demo.bicep`), decidido en
[ADR-012](adr/ADR-012-despliegue-de-demostracion-en-aks-de-1-nodo.md); diagrama y operación en [`despliegue-azure-demo.md`](despliegue-azure-demo.md). AKS completo (ADR-009) sigue siendo el destino de producción.

## 11. Riesgos y deuda consciente

| Riesgo | Mitigación actual | Evolución |
|---|---|---|
| Umbral de similitud mal calibrado | Configurable + *golden set* en tests | Evaluación continua con preguntas reales de médicos |
| Vector store en memoria se reconstruye al arrancar (coste de embeddings) | Corpus pequeño; indexación perezosa y cacheada | pgvector / Azure AI Search si el corpus crece ([ADR-010](adr/ADR-010-vector-store-y-embeddings.md)) |
| Retención Kafka vs reconstrucción de vista | 7 días ≫ duración de una estancia | Snapshot periódico o compactación |
| Un solo topic para 4 tipos de evento | Lo exige el reto; clave por paciente da orden | Separar por tipo si divergen los consumidores |
