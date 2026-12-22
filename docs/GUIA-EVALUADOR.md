# Guía rápida para el evaluador

Tres formas de probar el sistema, de la más rápida a la más completa. **Solo necesita `curl`** para la primera.

## 1. Probar la aplicación desplegada en Azure (2 minutos)
URL: **`http://vidacruz-triaje.eastus2.cloudapp.azure.com`** · La clave `X-API-Key` se entrega por separado.
Disponible de **lunes a viernes, 7:45 a. m. – 6:15 p. m. (hora de Colombia)**; fuera de ese horario está apagada para no pagar cómputo.

```bash
URL=http://vidacruz-triaje.eastus2.cloudapp.azure.com
KEY=<la clave que se le entregó>

# 1) Registrar un paciente crítico: responde nivel CRITICO, SLA de 5 minutos
curl -s $URL/triage/pacientes -H "X-API-Key: $KEY" -H 'Content-Type: application/json' -d @docs/ejemplos/e1.json

# 2) Cambiar su estado (use el "id" de la respuesta anterior)
curl -s -X PATCH $URL/triage/pacientes/<id>/estado -H "X-API-Key: $KEY" -H 'Content-Type: application/json' -d '{"estado":"EN_CONSULTA"}'

# 3) Vista de urgencias en tiempo real (llega por Kafka y Redis)
curl -s $URL/asistente/estado-urgencias -H "X-API-Key: $KEY"

# 4) Asistente clínico con citas de protocolos (RAG)
curl -s $URL/asistente/consulta -H "X-API-Key: $KEY" -H 'Content-Type: application/json' \
  -d '{"pregunta":"¿Cuáles son las medidas iniciales ante una crisis hipertensiva?"}'

# 5) Prueba completa (20 comprobaciones, incluye escalamiento por SLA y alertas)
API_KEY=$KEY SMOKE_URL=$URL python3 scripts/smoke-test.py --publico --escalamiento --requiere-llm
```
### ¿De dónde sale la clave (`X-API-Key`)?
* **En la demo de Azure:** se genera al azar al desplegar y se guarda en un `Secret` de Kubernetes; no está en el repositorio. Quien la entrega la obtiene con:
  ```bash
  KUBECONFIG=~/.kube/vidacruz-demo kubectl -n urgencias get secret urgencias-secrets -o jsonpath='{.data.API_KEY}' | base64 -d
  ```
  (`deploy-demo.sh up` también la imprime al terminar). Para cambiarla: `ROTAR_SECRETOS=1 ./deploy/azure/deploy-demo.sh up`.
* **Si despliega usted mismo** con `deploy-demo.sh up`, el script genera una clave propia y la imprime al final.
* **En local (`docker compose`):** `local-dev-only-key`, solo para desarrollo.

Sin clave todas las rutas responden 401. Más ejemplos: [`ejemplos/requests.http`](ejemplos/requests.http). Los datos de la demo no persisten entre encendidos.

### Con Postman (sin escribir comandos)
1. En Postman: **Import** → seleccione [`api/vidacruz.postman_collection.json`](api/vidacruz.postman_collection.json).
2. Abra la colección → pestaña **Variables** → pegue la clave en `apiKey` (la URL ya viene en `baseUrl`) → **Save**.
3. **Run collection**: ejecuta las 13 peticiones en orden (registra un paciente, cambia su estado, consulta al asistente, comprueba 400, 401 y 409) y cada una trae su comprobación.

### Documentación de la API (OpenAPI)
[`api/openapi.yaml`](api/openapi.yaml) describe las 9 rutas con ejemplos y errores. Para verla con Swagger sin instalar nada: abra <https://editor.swagger.io>, **File → Import file** y elija ese archivo
(o impórtelo en Postman como OpenAPI). Para el flujo de alertas en vivo (SSE) use `curl -N $URL/alertas/stream -H "X-API-Key: $KEY"`.

## 2. Levantarlo todo en su máquina (un comando)
Requiere Docker.
```bash
docker compose up --build        # clave local: local-dev-only-key (cabecera X-API-Key)
python3 scripts/smoke-test.py    # en otra terminal: 21 comprobaciones
```
Sin `OPENAI_API_KEY` el asistente responde 503 con un mensaje claro (modo degradado); con ella: `OPENAI_API_KEY=sk-... docker compose up --build`.

## 3. Ejecutar las pruebas automatizadas
Requiere Java 21 y Docker (las pruebas de integración usan PostgreSQL, Kafka y Redis reales con Testcontainers).
```bash
./mvnw verify                    # 117 pruebas; informe de cobertura en <módulo>/target/site/jacoco/index.html
```

## Resultados de las pruebas
| Qué se probó | Resultado |
|---|---|
| Pruebas unitarias y de integración (`./mvnw verify`) | **117 pruebas, 0 fallos** |
| Cobertura de líneas (JaCoCo) | triage 95 % · assistant 91 % · alert 90 % |
| Prueba de humo en `docker compose` | **21/21** |
| Prueba de humo en **Azure** (URL pública) | **20/20**, también después de apagar y encender el clúster y tras tirar Redis y Kafka |
| Carga en Azure: 300 registros con 40 conexiones simultáneas | 300 × 201, ~81/s, p95 0,7 s |
| **No bloqueante:** 100 registros mientras 15 consultas lentas al LLM están en curso | 100 × 201, p95 0,27 s: el LLM no frena al triaje |
| Redis caído | el registro sigue (201); la vista responde 503 en ~2 s y se recupera sola |
| Kafka caído | el registro sigue (201); los eventos se publican al volver, sin pérdidas y en orden (*at-least-once*; los consumidores deduplican) |
| PostgreSQL congelado (automatizada) | 503 `problem+json` en ≤ 10 s, sin colgarse; se recupera |
| Calidad del RAG contra el LLM real | ver [`evaluacion-rag.md`](evaluacion-rag.md) |

Detalle: [`pruebas.md`](pruebas.md) · [`pruebas-de-resiliencia.md`](pruebas-de-resiliencia.md) · [`despliegue-azure-demo.md`](despliegue-azure-demo.md) · decisiones en [`adr/`](adr/).
