# VidaCruz Urgencias — Triaje digital con asistente clínico

> **¿Viene a evaluarlo?** Empiece por la [guía rápida del evaluador](docs/GUIA-EVALUADOR.md): URL desplegada en Azure, comandos de prueba y resultados.

Sistema backend (APIs + eventos) de **3 microservicios Java reactivos**: Spring Boot 3.5 · WebFlux · Reactor · R2DBC ·
Kafka (reactor-kafka) · Resilience4j · Spring AI (RAG) · Redis · Docker · Kubernetes (AKS).

| Servicio | Puerto local | Responsabilidad |
|---|---|---|
| `triage-service` | 8081 | Registro, clasificación (RN-01), SLA y escalamiento (RF-03), auditoría, reporte SQL avanzado |
| `assistant-service` | 8082 | RAG sobre protocolos con anti-alucinación + vista de urgencias en tiempo real (Redis) |
| `alert-service` | 8083 | Alertas de escalamiento al equipo médico (RF-06): webhook Teams/Slack + SSE |

## Tecnologías

Java 21 · Spring Boot 3.5 (WebFlux, Security, Actuator) · Project Reactor · R2DBC y PostgreSQL con Flyway · Apache Kafka (reactor-kafka) · Redis ·
Spring AI · Resilience4j · Micrometer/OpenTelemetry · Maven · JUnit 5 y Testcontainers · Docker Compose · Kubernetes (Kustomize) · Bicep · GitHub Actions.

## Ejecutar localmente (un solo comando)

Requisitos: Docker. Nada más.

```bash
docker compose up --build
```

* Clave de API local por defecto: `local-dev-only-key` (cabecera `X-API-Key`). Para cambiarla: copie `.env.example` a `.env`.
  Es un valor **solo para desarrollo local**, que permite levantar todo con un comando: el código de los servicios no trae claves por defecto (sin variable de entorno no autentica nadie)
  y en Kubernetes/Azure las claves se generan al desplegar y viven en un `Secret`, nunca en el repositorio. La clave del LLM (`OPENAI_API_KEY`) siempre va por variable de entorno.
* Sin `OPENAI_API_KEY` el asistente arranca en **modo degradado** (503 en `/asistente/consulta`; el resto funciona).
  Con clave: `OPENAI_API_KEY=sk-... docker compose up --build` (cualquier proveedor OpenAI-compatible vía `LLM_BASE_URL`).
* Ver escalar rápido: `DEMO_SLA_NO_URGENTE_2=PT20S docker compose up --build` y registrar el paciente E5.
* Ejemplos de llamadas: [`docs/ejemplos/requests.http`](docs/ejemplos/requests.http).

## Configurar el LLM (OpenAI)

El asistente clínico usa OpenAI por defecto (chat `gpt-4o-mini` y embeddings `text-embedding-3-small`).
La clave **siempre va por variable de entorno**; nunca se commitea.

1. Cree una API key en <https://platform.openai.com/api-keys> (conviene fijar un límite de gasto mensual en el panel).
2. Páselo al arrancar, o guárdelo en `.env` (git lo ignora; plantilla en `.env.example`):

   ```bash
   OPENAI_API_KEY=sk-... docker compose up --build
   ```

3. Pruebe una consulta con cita y una sin coincidencia (ejemplos en [`docs/ejemplos/requests.http`](docs/ejemplos/requests.http)):

   ```bash
   curl -s -X POST http://localhost:8082/asistente/consulta \
     -H 'X-API-Key: local-dev-only-key' -H 'Content-Type: application/json' \
     -d '{"pregunta":"¿Cuáles son las medidas iniciales ante una crisis hipertensiva?"}'
   ```

| Variable | Valor por defecto | Para qué |
|---|---|---|
| `OPENAI_API_KEY` | vacío | Clave del proveedor. Sin ella: modo degradado (503 con `Retry-After`), el resto del sistema sigue funcionando |
| `LLM_CHAT_MODEL` | `gpt-4o-mini` | Modelo de chat |
| `LLM_EMBEDDING_MODEL` | `text-embedding-3-small` | Modelo de embeddings para el RAG |
| `LLM_BASE_URL` | `https://api.openai.com` | Cambiar para Azure OpenAI u otro proveedor OpenAI-compatible (p. ej. Ollama) |

> Privacidad: el RAG envía al proveedor solo la pregunta del médico y los fragmentos del protocolo; los eventos de Kafka y
> las alertas no llevan nombres ni signos vitales. Para datos reales de pacientes use Azure OpenAI con contrato de datos.

## Tests

```bash
./mvnw verify                         # unitarios + integración (Testcontainers: PostgreSQL, Kafka, Redis; requiere Docker). 117 pruebas
python3 scripts/smoke-test.py         # humo extremo a extremo contra `docker compose up` (flujo real entre los 3 servicios)
```

Cobertura medida con JaCoCo: 90–95 % de líneas por módulo. Estrategia completa, qué no está cubierto y cómo ejecutar cada nivel:
[`docs/pruebas.md`](docs/pruebas.md).

| Cubre | Dónde |
|---|---|
| Clasificación E1–E6, fronteras de cada umbral, queja administrativa | `ClasificadorTriageTest` |
| Transiciones válidas/inválidas (dominio, servicio y HTTP 409) | `EstadoClinicoTest`, `TriageServiceTest`, `PacienteApiIT` |
| Idempotencia del escalamiento, nunca escalar EN_CONSULTA/ALTA, concurrencia | `EscalamientoIT` |
| Auditoría inmutable (API y trigger en BD), contrato de eventos (JSON Schema) | `PacienteApiIT` |
| SQL avanzado RF-05 con valores calculados a mano | `ReporteOperacionIT` |
| Citas RAG, "sin coincidencia sin alucinación", cita inventada, inyección, circuito abierto | `RagServiceTest`, `ConsultaApiIT` |
| Vista Redis desde Kafka (duplicados, mensajes malformados) | `EstadoUrgenciasIT` |
| Alertas: dedupe, canal caído, reintentos y circuito del webhook, SSE | `AlertaServiceTest`, `WebhookChannelTest`, `AlertaIT` |

El LLM y los embeddings se sustituyen por dobles deterministas (`FakeLlm`, `HashingEmbeddingModel`).

## Arquitectura

```mermaid
flowchart LR
  REC[Recepción] -- REST --> TRI[triage-service]
  MED[Médicos] -- REST --> ASI[assistant-service]
  TRI --> PG[(PostgreSQL)]
  TRI -- "outbox relay" --> K{{Kafka triaje.eventos}}
  K --> ASI --> R[(Redis)]
  K --> ALE[alert-service] --> R
  ASI -- "CircuitBreaker + TimeLimiter" --> LLM[[LLM OpenAI-compatible]]
  ALE -- webhook / SSE --> EQ[Equipo médico]
```

Detalle completo (flujos, modelo de datos, resiliencia, seguridad): [`docs/01-arquitectura.md`](docs/01-arquitectura.md).
Supuestos y ambigüedades: [`docs/00-analisis-y-supuestos.md`](docs/00-analisis-y-supuestos.md).

## Decisiones clave (ADR)

| ADR | Decisión |
|---|---|
| [001](docs/adr/ADR-001-descomposicion-en-servicios.md) | 3 servicios; alertas separadas para no acoplar el núcleo clínico a canales externos |
| [002](docs/adr/ADR-002-formato-y-contrato-de-eventos.md) | JSON con envelope versionado, clave = pacienteId, sin DTOs compartidos, sin PII |
| [003](docs/adr/ADR-003-outbox-transaccional-y-semantica-de-entrega.md) | Transactional Outbox + consumidores idempotentes: triage no depende de Kafka |
| [004](docs/adr/ADR-004-rag-anti-alucinacion.md) | RAG en 4 capas: gate por umbral (sin LLM), prompt cerrado, citas por id validadas, fuentes del corpus |
| [005](docs/adr/ADR-005-modo-degradado-del-llm.md) | Resilience4j: TimeLimiter + CircuitBreaker, 503 claro, readiness sin LLM |
| [006](docs/adr/ADR-006-canal-de-alertas-rf06.md) | RF-06: webhook Teams/Slack + SSE, dedupe en Redis, datos mínimos |
| [007](docs/adr/ADR-007-sql-avanzado-reporte-operacion.md) | Reporte con CTE, `generate_series`, window functions, `FILTER`; p95 nearest-rank |
| [008](docs/adr/ADR-008-seguridad-api-key.md) | API key en tiempo constante, secretos por entorno / Key Vault |
| [009](docs/adr/ADR-009-plataforma-de-despliegue-azure.md) | AKS + PostgreSQL/Redis/Event Hubs gestionados, Bicep + Kustomize |
| [010](docs/adr/ADR-010-vector-store-y-embeddings.md) | Spring AI, vector store en memoria, embeddings OpenAI-compatibles |
| [011](docs/adr/ADR-011-herramienta-de-build-maven.md) | Maven multi-módulo con wrapper frente a Gradle |
| [012](docs/adr/ADR-012-despliegue-de-demostracion-en-aks-de-1-nodo.md) | Despliegue de demostración en AKS de 1 nodo con los manifests del repo (overlay `demo`), complementa a 009 |

## API resumida

| Método y ruta | Descripción |
|---|---|
| `POST /triage/pacientes` | RF-01. Campos: `nombreCompleto, edad, frecuenciaCardiaca, presionSistolica, presionDiastolica, spo2, temperatura, dolor, gcs, quejaPrincipal` |
| `PATCH /triage/pacientes/{id}/estado` | RF-02. `{"estado":"EN_CONSULTA"\|"ALTA"}`; 409 si la transición es inválida |
| `GET /triage/pacientes/{id}` · `/auditoria` | Detalle con flags y tiempo en estado · historial (solo lectura) |
| `GET /triage/reportes/operacion?desde&hasta` | RF-05 |
| `POST /asistente/consulta` | RF-04A. `{respuesta, fuentes:[{protocolo, seccion}]}`; 503 en modo degradado |
| `GET /asistente/estado-urgencias` | RF-04B |
| `GET /alertas/stream` · `/alertas/recientes` | RF-06 (SSE / últimas 50) |
| `GET /actuator/health/{liveness,readiness}` · `/actuator/prometheus` | Probes y métricas |

Configurables: SLA por nivel (`SLA_*`, duraciones ISO-8601), intervalo del monitor (`SLA_MONITOR_INTERVAL`),
umbral RAG (`RAG_MIN_SIMILARITY`), webhook (`ALERT_WEBHOOK_URL`), Kafka/Redis/BD por variables de entorno.

Modelo de datos e índices medidos con 300 000 pacientes: [`docs/optimizacion-de-datos.md`](docs/optimizacion-de-datos.md).

Comportamiento ante caídas de Kafka, Redis, PostgreSQL y el LLM, probado con compose: [`docs/pruebas-de-resiliencia.md`](docs/pruebas-de-resiliencia.md).

## Observabilidad y seguridad

Métricas: `triage_clasificacion_total{nivel}`, `triage_escalamientos_total`, `triage_outbox_pendientes`,
`asistente_llm_latencia_seconds`, `asistente_rag_total{resultado}`, `alertas_entregadas_total`, `resilience4j_circuitbreaker_*`.
Logs JSON (ECS) con `traceId`; OTLP opcional (`TRACING_EXPORT_ENABLED=true`). Seguridad: API key, validación estricta,
secretos solo por entorno, contenedores no-root con FS de solo lectura.

## Despliegue en Azure

**URL de la demo:** `http://vidacruz-triaje.eastus2.cloudapp.azure.com` (lunes a viernes, 7:45 a. m. – 6:15 p. m., hora de Colombia). La `X-API-Key` se entrega por separado.
Cómo probarla (curl, Postman, OpenAPI) y resultados: [guía del evaluador](docs/GUIA-EVALUADOR.md).

| Qué | Dónde |
|---|---|
| Demo desplegada: AKS de 1 nodo + ACR (verificada) | `deploy/azure/main-demo.bicep`, `deploy/azure/deploy-demo.sh`, `deploy/k8s/overlays/demo`, [guía](docs/despliegue-azure-demo.md) |
| Producción: AKS + servicios gestionados (no ejecutada) | `deploy/azure/main.bicep`, `deploy/k8s/overlays/azure`, [guía](docs/despliegue-azure.md) |
| CI | `.github/workflows/ci.yml` |

## Limitaciones conocidas (declaradas)

* **La demo de Azure no es de producción:** 1 nodo, sin alta disponibilidad, datos sin persistencia, solo HTTP y encendida en horario de evaluación.
  La arquitectura de producción (`main.bicep`, servicios gestionados) está escrita pero no se ha ejecutado en Azure.
* **RAG verificado con OpenAI (`gpt-4o-mini`) con dos conjuntos de preguntas:** 31/31 en el básico y 22/23 en el difícil (una palabra, errores,
  trampas, detalles ausentes, *injection*); corpus de 4 protocolos. Detalle, puntajes y fallos en [`docs/evaluacion-rag.md`](docs/evaluacion-rag.md).
  Las preguntas las escribió el autor del corpus (sesgo optimista) y el modelo no es 100 % determinista: el umbral 0,40 (configurable) debe
  recalibrarse con preguntas reales de médicos. Reproducible con `docs/rag/evaluar-golden-set.py`.
* **`PROTO-004` (qSOFA) lo añadió el autor** para cubrir un caso del golden set; los otros tres protocolos son los del enunciado. Debe validarlo un médico
  antes de cualquier uso clínico real.
* `slaMinutos` se redondea hacia arriba con mínimo 1 (el contrato lo exige entero ≥ 1). Solo se nota con SLA de demostración de segundos (p. ej. `PT20S` aparece como 1 min);
  los SLA reales son minutos exactos.
* La auditoría registra el cambio, no el actor (la API key no identifica usuarios; ver ADR-008).
* Alertas sin acuse de recibo ni re-escalamiento humano (ADR-006).
