# Despliegue de demostración en Azure (AKS de 1 nodo)

Despliega **los mismos manifests de Kubernetes del repositorio** (`deploy/k8s`, overlay `demo`) y la IaC en Bicep (`deploy/azure/main-demo.bicep`) en un AKS de **1 nodo**,
con PostgreSQL, Redis y Kafka dentro del clúster para no pagar servicios gestionados. Cualquiera con una suscripción de Azure puede reproducirlo con un comando.
Decisión y alternativas: [ADR-012](adr/ADR-012-despliegue-de-demostracion-en-aks-de-1-nodo.md). Destino de producción: [`despliegue-azure.md`](despliegue-azure.md) (ADR-009).

## Diagrama
```mermaid
flowchart LR
  U["Evaluador / médico<br/>curl o navegador"] -- "HTTP :80<br/>X-API-Key" --> LB

  subgraph AZ["Azure · grupo de recursos vidacruz-demo-rg"]
    ACR[("ACR Basic<br/>3 imágenes")]
    subgraph AKS["AKS · plano de control gratuito · 1 nodo"]
      LB["IP pública (LoadBalancer)<br/>NGINX gestionado (app routing)<br/>/triage · /asistente · /alertas"]
      subgraph NS["namespace urgencias · NetworkPolicy: denegar todo + excepciones"]
        TRI["triage-service"]
        ASI["assistant-service"]
        ALE["alert-service"]
        K{{"Kafka<br/>triaje.eventos"}}
        PG[("PostgreSQL<br/>sin persistencia")]
        R[("Redis<br/>con contraseña")]
      end
    end
  end

  OAI[["OpenAI API<br/>chat + embeddings"]]

  LB --> TRI
  LB --> ASI
  LB --> ALE
  TRI --> PG
  TRI -- "outbox" --> K
  K --> ASI
  K --> ALE
  ASI --> R
  ALE --> R
  ASI -- "HTTPS saliente" --> OAI
  ACR -. "pull de imágenes<br/>(rol AcrPull)" .-> NS
```
Los servicios solo se comunican por Kafka, igual que en [`01-arquitectura.md`](01-arquitectura.md).

## Ejecutarlo (evaluador o autor)
Requisitos: `az` con sesión (`az login --use-device-code`), `kubectl` (`az aks install-cli`), `docker`, `openssl`.
```bash
ENV_FILE=/ruta/a/.env ./deploy/azure/deploy-demo.sh up     # o: OPENAI_API_KEY=... ./deploy/azure/deploy-demo.sh up
```
Sin clave de OpenAI todo funciona salvo el asistente, que responde 503 claro (modo degradado, ADR-005). Al terminar imprime la URL (`http://<IP>`) y una API key **de la demo**.

| Paso | Qué hace |
|---|---|
| 1-2 | Registra proveedores y crea el grupo de recursos; despliega `main-demo.bicep` (ACR Basic + AKS de 1 nodo, NetworkPolicy activa, ingress gestionado) |
| 3 | Construye con Docker las 3 imágenes y las sube al ACR (se omiten si esa etiqueta ya existe) |
| 4-5 | Obtiene credenciales en un kubeconfig propio (`~/.kube/vidacruz-demo`, no toca el suyo); genera los secretos en un archivo temporal 0600 |
| 6 | `kubectl apply -k` del overlay `demo` con las imágenes del ACR; espera el *rollout* de los 6 despliegues |
| 7 | Espera la IP pública del ingress e imprime la URL |

Verificar de extremo a extremo (el script imprime el comando exacto):
```bash
API_KEY=<la que imprime el script> SMOKE_URL=http://<IP> python3 scripts/smoke-test.py --publico --escalamiento
```
En el demo el SLA del nivel 5 es de **20 s** (en el real son 120 min) solo para que se vea el escalamiento; el resto de SLA son los del enunciado.

## Costo y control
* Costo = 1 nodo + disco + IP pública/balanceador + ACR Basic. El plano de control de AKS es gratuito. **No se ha medido**; estímese en la calculadora de Azure (orden de decenas de dólares
  al mes con el nodo encendido), cubierto por el crédito de 200 USD de una cuenta nueva.
* `./deploy/azure/deploy-demo.sh stop` apaga el clúster (sin costo de cómputo; los datos de la demo se pierden: no hay persistencia) y `start` lo enciende.
* `./deploy/azure/deploy-demo.sh destroy` borra todo el grupo de recursos: costo cero.
* Cree una alerta de presupuesto (Cost Management → Budgets) y un límite de gasto mensual en OpenAI.

## URL pública y pruebas de carga y caída (2026-12-21)
URL base: **`http://vidacruz-triaje.eastus2.cloudapp.azure.com`** (nombre DNS gratuito de Azure sobre la IP del ingress; solo HTTP). Es solo API: `/triage/...`, `/asistente/...` y `/alertas/...`
(ejemplos en [`docs/ejemplos/requests.http`](ejemplos/requests.http)). Todas las rutas piden `X-API-Key`; **la clave se entrega por separado** (cómo obtenerla y rotarla: [`GUIA-EVALUADOR.md`](GUIA-EVALUADOR.md#de-dónde-sale-la-clave-x-api-key)), nunca en el repositorio.
Disponible en el horario de evaluación (ver abajo); los datos arrancan vacíos tras cada encendido.

Pruebas hechas contra esa URL, en el nodo único de 2 vCPU (ver [pruebas de resiliencia](pruebas-de-resiliencia.md) para las caídas con Testcontainers):
| Prueba | Resultado |
|---|---|
| 300 registros con 40 conexiones simultáneas | 300 × 201, ~81/s, p50 408 ms, p95 696 ms |
| 100 registros mientras 15 consultas al LLM están en curso | 100 × 201, p50 225 ms, p95 273 ms; las 15 consultas 200 (~3,3 s): la espera del LLM no bloquea el registro |
| Redis apagado | el registro sigue en 201 (~0,25 s); la vista de urgencias responde 503 en ~2 s; se recupera sola |
| Kafka apagado | el registro sigue en 201; al volver, todo se normaliza |
| Prueba de humo tras las caídas | 20/20 |

## Encendido programado (horario de evaluación)
El workflow [`.github/workflows/demo-horario.yml`](../.github/workflows/demo-horario.yml) enciende el clúster de **lunes a viernes a las 7:45 a. m.** (hora de Colombia, UTC-5) y lo apaga a las
**6:15 p. m.**, para pagar cómputo solo en horario de evaluación (~50 de 168 horas semanales). También se puede lanzar a mano (`workflow_dispatch`, acción `start` o `stop`).
* Usa un *service principal* con rol **Contributor solo sobre el grupo `vidacruz-demo-rg`**, guardado como secreto `AZURE_CREDENTIALS_DEMO`; se activa con la variable `DEMO_HORARIO=true`.
  Sin ellos (por ejemplo en un fork) no hace nada.
* Tras cada encendido espera a los datos y reinicia los servicios (PostgreSQL arranca vacío: los datos de la demo no persisten).
* **Verificado el 2026-12-21:** ciclo `stop` → `start` real. El clúster pasó a `Stopped` y volvió en ~6 min con los 6 pods en marcha; **la IP pública se conservó** (`57.165.68.63`) y la prueba de humo
  pública dio 20/20 después del reinicio. Los disparos por cron (`schedule`) aún no se han observado: GitHub puede retrasarlos unos minutos.
* Si se destruye el grupo (`destroy`) el workflow deja de aplicar; hay que volver a desplegar y recrear el service principal.

## Infraestructura como código: ¿Terraform?
No hace falta. La IaC es **Bicep** (nativo de Azure, sin archivo de estado ni herramienta extra), que cubre lo que pide el enunciado ("manifests de Kubernetes / IaC").
`main.bicep` define el destino de producción y `main-demo.bicep` el de la demostración. Terraform haría lo mismo con más piezas (estado remoto, proveedor); no aporta valor aquí.

## Límites declarados
* Sin alta disponibilidad ni persistencia (PostgreSQL, Redis y Kafka en pods con `emptyDir`); es una demostración. Producción: [`despliegue-azure.md`](despliegue-azure.md).
* HTTP por IP (sin dominio ni TLS); la API key viaja sin cifrar. Para HTTPS: un dominio + cert-manager (el Ingress base ya lo anticipa) o el add-on con Key Vault.
* Sin limitación de peticiones salvo `limit-rps` del ingress; la protección es la API key.
* **Estado de verificación (2026-12-21):** desplegado y verificado en `eastus2` con `Standard_D2s_v7`: los 6 pods en marcha y `scripts/smoke-test.py --publico --escalamiento --requiere-llm`
  contra la IP pública, **20/20 comprobaciones** (registro y clasificación, 401/400, ciclo de vida, vista de urgencias vía Kafka y Redis, auditoría, asistente con cita y sin coincidencia,
  escalamiento y alerta). La IP es temporal: cambia si se recrea el clúster.

## Qué falló al desplegar por primera vez (y quedó corregido)
Se documenta porque el primer despliegue real destapó supuestos que no se podían comprobar en local:
| Síntoma | Causa | Corrección |
|---|---|---|
| `AllocationFailed` en `swedencentral` y `RequestDisallowedByAzure` en `westeurope` | Sin capacidad de esa VM / región que no acepta clientes nuevos en la cuenta | Región y tamaño por defecto verificados (`eastus2`, `Standard_D2s_v7`); se pueden cambiar con `LOCATION` y `NODE_SIZE` |
| Pods de datos rechazados (`FailedCreate`) | El namespace impone PodSecurity `restricted` y PostgreSQL, Redis y Kafka no declaraban contexto de seguridad | `runAsNonRoot`, `seccompProfile`, sin escalada de privilegios y `capabilities: drop ALL` en `deps.yaml` |
| Pods en `Pending` por CPU insuficiente | El ingress gestionado reserva 2 x 500m, Workload Identity 200m y el sistema ~800m en un nodo de 1900m asignables | Ingress a 1 réplica, Workload Identity apagado (el emisor OIDC no se puede desactivar) y solicitudes de CPU mínimas (los límites no cambian) |
| PostgreSQL en `CrashLoopBackOff` (`chmod ... Operation not permitted`) | `initdb` sin root no puede cambiar permisos de la raíz del volumen | `PGDATA` en un subdirectorio |
| triage-service en `CrashLoopBackOff` | Arrancó antes que PostgreSQL y Flyway no encontró la base | El script reinicia los servicios cuando los datos están listos |
