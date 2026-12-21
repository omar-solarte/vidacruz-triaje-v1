# Despliegue en Azure (AKS) — guía y estado real

> **Estado honesto:** el repositorio contiene *todo* lo necesario para desplegar (Bicep, manifests, script y pipeline),
> pero **no se ejecutó un despliegue real** porque requiere una suscripción Azure con credenciales y un proveedor LLM
> con API key, que no están disponibles en este entorno de desarrollo. Los manifests se validaron sintácticamente (YAML)
> y el sistema completo se verificó con `docker compose` y Testcontainers. Los Bicep/`deploy.sh` **no se han ejecutado**:
> trátelos como plantillas revisadas, no como código probado en una suscripción.

## Qué se crea (ADR-009)

| Recurso | Servicio Azure | Notas |
|---|---|---|
| Registro de imágenes | Azure Container Registry (Basic) | AKS con rol `AcrPull` |
| Orquestador | AKS (2 × D2s_v5), Key Vault CSI, OIDC/Workload Identity | probes, HPA, PDB, NetworkPolicy |
| Base de datos | PostgreSQL Flexible Server 16 (B1ms) | R2DBC + Flyway (JDBC solo al arrancar) |
| Cache/Vista | Azure Cache for Redis (Basic C0, TLS) | vista de urgencias + dedupe de alertas |
| Mensajería | Event Hubs Standard (endpoint Kafka, SASL_SSL, 6 particiones) | mismo cliente Kafka; solo cambia la configuración |
| Entrada | NGINX Ingress + TLS (cert-manager/Let's Encrypt) | `proxy-buffering: off` para SSE |

> Event Hubs soporta productor idempotente en Standard; las transacciones Kafka no se usan (el diseño no las necesita: outbox).

## Un solo comando

```bash
PREFIX=vidacruz1 LOCATION=eastus2 HOST=urgencias.<IP>.nip.io \
PG_ADMIN_PASSWORD='<pwd>' LLM_API_KEY='<key>' ./deploy/azure/deploy.sh
```

Hace: resource group → Bicep → build/push de las 3 imágenes → credenciales AKS → ingress-nginx → `Secret` →
`kubectl apply -k deploy/k8s/overlays/azure` → espera del *rollout*. Imprime la API key generada.

## Prueba rápida sin servicios gestionados
`deploy/k8s/overlays/demo` agrega PostgreSQL, Redis y Kafka **dentro del clúster** (sin persistencia ni HA, solo demo).

## Verificación posterior

```bash
curl https://$HOST/actuator/health/readiness            # sondas (solo red interna en producción)
curl -H "X-API-Key: $API_KEY" -X POST https://$HOST/triage/pacientes -d @docs/ejemplos/e1.json -H 'Content-Type: application/json'
curl -H "X-API-Key: $API_KEY" https://$HOST/asistente/estado-urgencias
```

## CI/CD (`.github/workflows/ci.yml`)
* **Siempre:** `./mvnw verify` (unitarias + integración con Testcontainers).
* **Solo `main` y `vars.DEPLOY_AZURE == 'true'`:** build/push a ACR y `kubectl apply -k`. Secretos de GitHub requeridos:
  `AZURE_CREDENTIALS`, `ACR_NAME`, `AKS_RG`, `AKS_NAME`, `INGRESS_HOST`. Para este camino, edite los marcadores
  `<NAMESPACE> <PG> <REDIS>` del overlay `azure` con los nombres reales (el script `deploy.sh` los parametriza solo).

## Consideraciones de producción pendientes (deuda declarada)
Private Link y VNet para PostgreSQL/Redis/Event Hubs · Key Vault como única fuente de secretos (hoy `kubectl create secret`)
· `Workload Identity` en vez de cadenas de conexión · Azure Monitor/Managed Prometheus + OTLP · backups y PITR probados
· múltiples zonas de disponibilidad · WAF delante del ingress · Azure OpenAI en lugar de OpenAI público (datos de salud).
