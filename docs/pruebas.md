# Estrategia de pruebas

Cuatro niveles, de lo más rápido a lo más cercano a producción. Cada uno se ejecuta con un comando.

| Nivel | Qué comprueba | Comando | Requiere |
|---|---|---|---|
| **Unitarias** | Reglas de dominio puras (clasificación E1–E6 y fronteras, SLA, transiciones), RAG con LLM y embeddings simulados, manejadores de error | `./mvnw test` | Java 21 |
| **Integración** | Cada servicio con **PostgreSQL, Kafka y Redis reales** (Testcontainers): API, escalamiento idempotente, auditoría inmutable, SQL del reporte, vista de urgencias, alertas, **caída de Kafka** | `./mvnw verify` | Java 21 y Docker |
| **Humo extremo a extremo** | El sistema completo en `docker compose`: los tres servicios hablando por Kafka, Redis y PostgreSQL de verdad | `python3 scripts/smoke-test.py` | `docker compose up` |
| **Calidad del RAG** | Citas, rechazo sin protocolo, *injection*, preguntas difíciles, contra un LLM real | `python3 docs/rag/evaluar-golden-set.py` | `OPENAI_API_KEY` |

El CI (`.github/workflows/ci.yml`) ejecuta `verify` y la prueba de humo en cada push (ambos jobs verificados en verde en GitHub Actions); la calidad del RAG se ejecuta a mano porque consume la clave de OpenAI.

## Estado medido (2026-12-21)
* `./mvnw verify`: **117 pruebas, 0 fallos**.
* **Cobertura** (JaCoCo, unitarias + integración; informe en `<módulo>/target/site/jacoco/index.html` tras `verify`):

| Módulo | Líneas | Ramas |
|---|---|---|
| triage-service | 95 % | 77 % |
| assistant-service | 91 % | 71 % |
| alert-service | 90 % | 62 % |

* Prueba de humo: **21/21** comprobaciones contra el compose (con LLM real y escalamiento). Se comprobó que **falla** si algo está mal (con una API key
  equivocada fallan 10 comprobaciones y sale con código 1).

## Prueba de humo (`scripts/smoke-test.py`)
Recorre el flujo real: salud de los servicios → 401 sin clave y 400 con el campo inválido → registro y clasificación (E1 = CRÍTICO, SLA 5 min) → ciclo de vida
(`EN_CONSULTA`, 409 en transición inválida, `ALTA`) → la **vista de urgencias** cambia vía Kafka → Redis y vuelve a su valor tras el alta → auditoría en orden →
consulta del asistente (con cita, o 503 claro si no hay LLM) → con `--escalamiento`: el monitor escala por SLA, la auditoría registra `ESCALAMIENTO` una sola vez y
`alert-service` recibe la alerta → métricas Prometheus.

Opciones: `--escalamiento` (requiere `DEMO_SLA_NO_URGENTE_2=PT20S` al levantar el compose), `--requiere-llm` (falla si el asistente está en modo degradado).

## Caída de Kafka automatizada (`OutboxKafkaCaidoIT`)
Pausa el contenedor de Kafka y verifica, con el productor real: el registro sigue devolviendo 201, el **escalamiento por SLA también funciona sin broker**, los
eventos quedan retenidos en el outbox (el relay falla y reintenta sin marcarlos publicados), el *readiness* no depende de Kafka y, al reanudarlo, cada evento
se publica **sin pérdidas y en orden** (entrega *at-least-once*: puede repetirse con el mismo `eventId`, que los consumidores deduplican) (`paciente_registrado`, `paciente_escalado`). Antes esto solo se había probado a mano
([`pruebas-de-resiliencia.md`](pruebas-de-resiliencia.md)).

## Caídas de Redis y PostgreSQL automatizadas (`RedisCaidoIT`, `PostgresCaidoIT`)
Pausan el contenedor (SIGSTOP), que es la caída más difícil: las conexiones quedan abiertas pero sin respuesta. Verifican 503 con `Retry-After` y `problem+json`,
que el *readiness* baja y el *liveness* sigue OK, y que todo se recupera solo. En Redis además comprueban que un evento llegado durante la caída no se pierde.
`RedisCaidoIT` se validó por mutación: al quitar la corrección del 503, falla con `esperaba 503, recibió 500`.

**Hallazgo de `PostgresCaidoIT`:** con la base *congelada* (no apagada) las peticiones y el *readiness* se colgaban indefinidamente, porque `max-acquire-time` solo
acota la espera por una conexión libre. Se corrigió con `LimiteDeTiempoFilter` (tope de 10 s por petición, 503) y `BaseDeDatosHealthIndicator` (plazo de 3 s).
Las pruebas manuales anteriores solo apagaban el contenedor y no lo detectaron.

## Qué no está cubierto
* **Ramas** de alert-service (62 %): sobre todo rutas de error del consumidor y del webhook.
* `SpringAiLlmGateway`: solo se ejercita con un LLM real (golden sets), no en `verify`.
* Sin pruebas de carga ni de concurrencia con varias réplicas.
