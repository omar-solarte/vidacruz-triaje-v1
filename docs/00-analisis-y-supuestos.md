# 00 · Análisis del problema, trazabilidad y supuestos

> Este documento se escribió **antes de codificar**. Fija qué se construye, qué es ambiguo y qué supuestos
> asumimos. Cada decisión relevante tiene su ADR en [`docs/adr`](adr/).

## 1. Problema en una frase

VidaCruz (12 salas de urgencias) necesita (a) clasificar y vigilar el tiempo de espera de pacientes de forma
**objetiva, trazable y auditable**, y (b) dar a los médicos un **asistente de protocolos que jamás invente
contenido clínico**.

## 2. Atributos de calidad que gobiernan el diseño (ordenados)

| # | Atributo | Por qué importa aquí | Cómo se materializa |
|---|----------|----------------------|---------------------|
| 1 | **Seguridad clínica / corrección** | Un error de clasificación o una alucinación daña pacientes | Reglas clínicas en dominio puro y 100 % testeado; RAG con *gate* determinista + validación de citas (ADR-004) |
| 2 | **Disponibilidad del núcleo (Triage)** | Triage no puede caer por culpa de IA, Kafka o alertas | Triage no tiene dependencias síncronas salientes; *Transactional Outbox* (ADR-003); readiness solo depende de la BD |
| 3 | **Trazabilidad / auditoría** | Requisito legal y clínico (RN-04) | Tabla de auditoría *append-only* reforzada con trigger en BD |
| 4 | **Reactividad real** | Se penaliza bloquear el event loop | R2DBC, reactor-kafka, WebClient, Lettuce; lo inevitablemente bloqueante (embeddings de Spring AI) se aísla en `boundedElastic` |
| 5 | **Resiliencia / degradación elegante** | El proveedor de LLM fallará | Circuit breaker + timeout + fallback 503 explícito (ADR-005) |
| 6 | **Observabilidad** | Operar 12 salas 24/7 | Probes, métricas Micrometer, logs JSON con traceId, OTel opcional |
| 7 | **Privacidad** | Datos de salud (Ley 1581/2012 CO, equivalentes) | Minimización de datos en eventos y alertas (ADR-006) |

## 3. Trazabilidad de requerimientos

| Req. | Servicio | Resolución | Verificación |
|------|----------|-----------|--------------|
| RF-01 | triage | `POST /triage/pacientes`, Bean Validation + regla cruzada PAD<PAS, `ClasificadorTriage` (dominio puro), evento vía outbox | `ClasificadorTriageTest` (E1–E6 + fronteras), `PacienteApiIT` |
| RF-02 | triage | Máquina de estados en dominio, `UPDATE … WHERE estado = :anterior` (control optimista), auditoría + outbox en la misma transacción | `EstadoClinicoTest`, `PacienteApiIT` |
| RF-03 | triage | `SlaMonitor` (`Flux.interval`) + `UPDATE` condicional atómico; SLA e intervalo configurables | `EscalamientoIT` |
| RF-04A | asistente | RAG (Spring AI) con umbral de similitud, prompt cerrado, salida estructurada, validación de citas | `RagServiceTest`, `ConsultaApiIT` |
| RF-04B | asistente | Consumidor `triaje.eventos` → proyección en Redis (sets por nivel) | `VistaUrgenciasProyectorTest`, `EstadoUrgenciasIT` |
| RF-05 | triage | Una consulta SQL con CTE, `generate_series`, `ROW_NUMBER/COUNT OVER`, `FILTER` | `ReporteOperacionIT` |
| RF-06 | alertas | Tercer microservicio: consume `paciente_escalado` → webhook (Teams/Slack) + SSE (ADR-006) | `AlertaServiceTest`, `WebhookChannelTest` |
| RN-01/02 | triage | Dominio puro; SLA por nivel configurable y **congelado en el paciente** al registrarlo | Tests de dominio |
| RN-03 | triage | Idempotencia a nivel de BD (`WHERE estado='REGISTRADO' AND NOT escalado`) | `EscalamientoIT` |
| RN-04 | triage | `auditoria_clinica` append-only + trigger que rechaza UPDATE/DELETE; sin endpoints de borrado | `AuditoriaIT` |
| RN-05 | asistente | Defensa en profundidad de 4 capas (ADR-004) | `RagServiceTest` |

## 4. Ambigüedades detectadas y decisión tomada

| # | Ambigüedad | Decisión | Razón |
|---|-----------|----------|-------|
| A1 | RN-01 nivel 5 "queja pertenece a la lista": ¿igualdad o *contains*? | Igualdad tras normalizar (minúsculas, sin tildes, trim, espacios colapsados) | *Contains* clasificaría "dolor de seguimiento de herida" como administrativo: riesgo clínico. Fallar hacia el lado seguro (nivel 4) |
| A2 | Nombres de nivel: la tabla dice 1 CRITICO, 2 URGENTE, 3 URGENTE_2, 4 NO_URGENTE, 5 NO_URGENTE_2 | Se expone `nivel` (nombre) y `nivelNumero` (1–5) | Ambos son útiles; el nombre es el contrato del enunciado |
| A3 | Fronteras: P. sistólica 90–100 es nivel 2, `< 90` nivel 1; FC 90–120 nivel 3, `> 120` nivel 1 | Se implementa literal con límites inclusivos/exclusivos del enunciado; tests de frontera (89/90, 100/101, 120/121…) | Las fronteras son donde se cometen los errores clínicos |
| A4 | Un paciente escalado que luego pasa a `EN_CONSULTA`: ¿se limpia el flag? | **No**. El flag `escalado` es persistente | "flag persistente" (RF-03); además es dato de auditoría de calidad |
| A5 | Auditoría del escalamiento: estado anterior/nuevo (no cambia el estado) | `estado_anterior = estado_nuevo = REGISTRADO`, `tipo_evento = PACIENTE_ESCALADO` | RN-04 pide "estado anterior y nuevo" también para cambios de *flag* |
| A6 | Transición al mismo estado (`REGISTRADO→REGISTRADO`) | 409 | No está en la lista de transiciones válidas |
| A7 | "Tiempo de espera" RF-05 | `fecha_primera_consulta − fecha_registro`, en minutos con decimales. Pacientes que nunca entraron a consulta (alta directa) **cuentan en el total** pero **no en el promedio/p95** | La espera se define "hasta la primera entrada a consulta" |
| A8 | Agrupación por hora de RF-05 | Hora UTC de `fecha_registro` (cubeta `date_trunc('hour')`), incluye horas vacías con 0 | Reproducible y sin ambigüedad de zona; el cliente convierte a hora local |
| A9 | p95 | *Nearest-rank* con *window functions* (`ROW_NUMBER() OVER`, `COUNT() OVER`) | Cumple la exigencia de SQL avanzado y es determinista (ver ADR-007) |
| A10 | "Pacientes activos" RF-04B | Todo paciente cuyo último evento no es `paciente_alta` (REGISTRADO + EN_CONSULTA) | Literal del enunciado |
| A11 | RF-04A sin protocolo: ¿HTTP 404 o 200? | **200** con `respuesta` = aviso y `fuentes: []` | Es una respuesta válida del dominio, no un error del cliente |
| A12 | Autenticación | API key por cabecera `X-API-Key` (claves por variable de entorno, comparación en tiempo constante) | JWT requiere IdP; no hay usuarios finales aquí, son M2M/clientes internos (ADR-008) |
| A13 | RF-06 abierto | Servicio `alert-service` con webhook (compatible Teams/Slack) + SSE | ADR-006 |
| A14 | Eventos y PII | Los eventos **no incluyen nombre ni signos vitales**, solo `pacienteId`, nivel, estados | Minimización de datos de salud (ADR-006) |
| A15 | Despliegue en Azure | Se entregan manifests K8s (kustomize), Bicep y workflow CI/CD. **La URL pública requiere credenciales de suscripción Azure que no se pueden generar desde este repositorio** | Honestidad: ver `docs/despliegue-azure.md` |

## 5. Fuera de alcance (declarado)

Frontend, gestión de usuarios/roles clínicos finos, multi-tenant por sala (se modela una sola cola global; el `salaId`
sería la evolución natural y está pensado como clave de partición adicional), HL7/FHIR.
