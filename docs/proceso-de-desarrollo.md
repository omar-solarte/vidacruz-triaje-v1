# Proceso de desarrollo y regla de commits

## Regla de proyecto (no negociable)

1. **Commits muy cortos**: un solo motivo de cambio, normalmente 1–3 archivos (una clase + su test, un documento, una config).
2. **Se commitea durante el trabajo**, no al final: cada paso en verde (compila / tests pasan) se commitea al terminar.
3. Mensaje corto en imperativo con prefijo: `docs:` `feat:` `test:` `build:` `ci:` `chore:` `fix:` `refactor:`.
4. Nunca mezclar documentación, código y configuración en el mismo commit. Nunca reescribir fechas.
5. Test y código van en commits separados (primero el test que falla, luego el código; o el código y su test inmediatamente después).
6. Se crea el repositorio **vacío al inicio** y se hace `push` al terminar cada fase.

## Ciclo de vida: de la idea a producción

| # | Fase | Qué se hace | Entregable | Commits típicos |
|---|---|---|---|---|
| 0 | Idea y alcance | Problema, usuarios, objetivo, qué NO se hace | `README` mínimo | `docs: define el problema y el alcance` |
| 1 | Requisitos | Funcionales, reglas de negocio, atributos de calidad, supuestos y ambigüedades | `docs/00-analisis` | `docs: agrega requisitos RF-01..06`, `docs: agrega reglas RN`, `docs: registra supuestos` |
| 2 | Investigación | Spikes de riesgo técnico (¿Spring AI + R2DBC conviven? ¿Event Hubs soporta idempotencia?) | notas / ADR | `docs: spike de vector store` |
| 3 | Arquitectura | Contexto, servicios, datos, eventos, resiliencia, seguridad; **un ADR por decisión** | `docs/01-arquitectura`, `docs/adr/*` | un commit por ADR y por diagrama |
| 4 | Repositorio y estándares | `.gitignore`, licencia, convenciones, CI vacío, plantilla de README | repo listo | `chore: agrega gitignore`, `ci: build en cada push` |
| 5 | Esqueleto | POM padre, módulos, `Application` vacía, `/actuator/health`, Dockerfile | app que arranca | `build: agrega pom padre`, `feat: arranca triage-service`, `build: agrega dockerfile` |
| 6 | Dominio (TDD) | Reglas puras con pruebas **primero** | dominio 100 % testeado | `test: clasifica E1-E6`, `feat: clasificador de triaje`, `test: fronteras de umbrales` |
| 7 | Casos de uso y puertos | Orquestación, interfaces de repositorio/eventos | capa application | `feat: puerto PacienteRepository`, `feat: caso de uso registrar` |
| 8 | Adaptadores | BD (migraciones + repos), Kafka, Redis, LLM, web, seguridad | infraestructura | `feat: migración V1`, `feat: repositorio R2DBC`, `feat: controlador POST pacientes` |
| 9 | Integración | Testcontainers, contrato de eventos, pruebas end-to-end | suite verde | `test: IT de registro`, `test: IT de escalamiento` |
| 10 | Transversales | Resiliencia, observabilidad, errores uniformes, validaciones | NFRs cumplidos | `feat: circuit breaker del LLM`, `feat: métricas de clasificación` |
| 11 | Empaquetado local | Docker Compose un comando, `.env.example`, ejemplos HTTP | `docker compose up` | `build: agrega docker compose`, `docs: ejemplos http` |
| 12 | CI/CD | Pipeline: build, test, imagen, escaneo | pipeline verde | `ci: tests con testcontainers`, `ci: publica imagen` |
| 13 | Infraestructura como código | Bicep/Terraform, manifests K8s, secretos | IaC revisado | `build: manifests base`, `build: bicep acr y aks` |
| 14 | Pre-producción | Despliegue a staging, pruebas de humo, carga, seguridad, calibración (p. ej. umbral RAG) | informe de pruebas | `test: humo en staging`, `fix: umbral rag` |
| 15 | Producción | Despliegue gradual (rolling/canary), *rollback* probado, runbook, alertas | release `v1.0.0` | `docs: runbook`, `chore: release 1.0.0` (tag) |
| 16 | Operación | Monitoreo, incidentes, post-mortems, deuda técnica | backlog vivo | `fix:`, `refactor:`, `docs: postmortem` |

## Cómo se ve un día de trabajo (ejemplo, fase 6)

```text
test: clasifica ejemplos E1-E6          ← falla
feat: clasificador de triaje            ← pasa
test: fronteras de FC y SpO2
feat: ajusta fronteras de umbral
test: queja administrativa nivel 5
feat: normaliza queja administrativa
```

Cada línea es un `git commit` hecho en el momento, con la suite en verde (salvo el commit `test:` inicial de un ciclo TDD).

## Definición de "terminado" por fase
Compila · pruebas en verde · documentación actualizada · commit hecho y `push`.
