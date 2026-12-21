# Pruebas de resiliencia (caídas reales con docker compose)

Cada dependencia se detuvo con `docker compose stop <servicio>` con el sistema en marcha y se observó la respuesta de los
demás componentes. Fecha de la ejecución: 2026-12-20. Reproducible: `docker compose up --build -d` y los comandos de abajo.

## Resultados

| Se detiene | Registro de pacientes (triage) | Otros efectos observados | Recuperación |
|---|---|---|---|
| **Kafka** | `201`; el triaje no se entera. `triage_outbox_pendientes` sube a 3 | Readiness del triaje sigue `200` | Al volver Kafka el relay publica los 3 eventos, pendientes = 0, la vista de urgencias refleja los 3 pacientes. Sin pérdida ni duplicados |
| **Redis** | `201` | `/asistente/estado-urgencias` → `503` + `Retry-After: 5`; readiness del asistente `503`; readiness del triaje `200` | Vuelve a `200` al recuperarse; con AOF la vista se conserva |
| **assistant-service** | `201`; readiness del triaje y de alertas `200` | — | Al reiniciar, el consumidor retoma desde su offset y procesa lo registrado mientras estuvo caído |
| **PostgreSQL** | `503` + `Retry-After: 5` (`problem+json`); antes de la corrección era `500` | Readiness del triaje `503` (sale del balanceo), liveness `200` (no se reinicia el pod); el asistente sigue respondiendo | Registro vuelve a `201` y readiness a `200` en ~40 s |
| **LLM** (sin `OPENAI_API_KEY`) | No afecta | `/asistente/consulta` → `503` modo degradado | Con la key correcta responde con citas |

## Hallazgos y correcciones (hechos a partir de estas pruebas)
1. **Redis caído devolvía `500`**, no `503`: el cliente lanza `QueryTimeoutException` (timeout), no `RedisConnectionFailureException`.
   Corregido en `ApiExceptionHandler` del asistente, con test.
2. **PostgreSQL caído devolvía `500`** en el registro (`CannotCreateTransactionException`). Ahora `503` con `Retry-After`,
   sin filtrar detalles internos. Con test.
3. **La vista de urgencias se perdía al reiniciar Redis** (3 activos → 1) porque estaba sin persistencia. En compose ahora
   usa AOF (`appendonly yes`) y un volumen.

## Límites declarados
* **Azure Cache for Redis Basic no persiste datos**: si se reinicia, la vista queda incompleta hasta que los pacientes
  cambien de estado. Para producción: Standard/Premium con persistencia, o reconstruir la vista desde `triaje.eventos`
  (retención 7 días) o desde una consulta a triage. Es deuda conocida.
* No se probó la caída con **varias réplicas** del triaje ni la pérdida de red parcial (solo parada limpia de contenedores).
* El *backlog* del outbox no tiene alerta definida; la señal es la métrica `triage_outbox_pendientes`.

## Cómo repetirlo
```bash
docker compose up --build -d
docker compose stop kafka     # registrar pacientes, ver triage_outbox_pendientes, luego: docker compose start kafka
docker compose stop redis     # GET /asistente/estado-urgencias → 503
docker compose stop postgres  # POST /triage/pacientes → 503
```

## Base de datos congelada (no apagada)
Apagar PostgreSQL rechaza las conexiones y se responde 503 enseguida. Congelarlo (red caida, proceso colgado) es distinto: las conexiones del pool siguen abiertas y la
consulta nunca vuelve. Detectado con `PostgresCaidoIT` (ver [`pruebas.md`](pruebas.md)): las peticiones y el readiness se colgaban. Corregido con un tope de 10 s por
peticion a `/triage/**` (503 + `Retry-After`) y un indicador de salud con plazo de 3 s. Configurable: `triage.http.request-timeout`, `triage.health.db-timeout`.
