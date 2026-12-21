# ADR-009 · Plataforma de despliegue en Azure: AKS + servicios gestionados

* **Estado:** Aceptada (destino de producción). Para la demostración sin costo ver [ADR-012](ADR-012-despliegue-de-demostracion-en-aks-de-1-nodo.md)

## Opciones
| Opción | A favor | En contra |
|---|---|---|
| Azure Container Apps | Más simple, escala a cero, KEDA incluido | El reto pide manifests Kubernetes; ACA usa su propio modelo |
| **AKS** (elegida) | Manifests K8s estándar (Deployment/Service/probes/HPA), portables; control fino de red y *workload identity* | Más operación (mitigada con clúster pequeño y Bicep) |

## Decisión
* **AKS** con 3 Deployments (`triage`, `assistant`, `alert`), `Service` ClusterIP, `Ingress` (NGINX) con TLS,
  `HorizontalPodAutoscaler`, `PodDisruptionBudget`, probes `startup/liveness/readiness`, `securityContext`
  restrictivo, `resources` y `NetworkPolicy`.
* **Datos gestionados** (no StatefulSets propios): Azure Database for PostgreSQL Flexible Server,
  Azure Cache for Redis, **Azure Event Hubs con endpoint Kafka** (protocolo Kafka 1.0+ / SASL_SSL PLAIN). El código
  usa clientes Kafka estándar: cambiar entre Kafka propio y Event Hubs es solo configuración
  (`KAFKA_BOOTSTRAP_SERVERS`, `KAFKA_SECURITY_*`).
* **IaC:** Bicep (`deploy/azure/main.bicep`) para ACR, AKS, PostgreSQL, Redis y Event Hubs. **Kustomize**
  (`deploy/k8s/base` + overlays `azure` y `demo`) para el clúster. Overlay `demo` levanta Postgres/Redis/Kafka
  dentro del clúster para una prueba rápida sin servicios gestionados.
* **CI/CD:** GitHub Actions: build + tests (Testcontainers) → imágenes a ACR → `kubectl apply -k`.
* Secretos desde Key Vault (CSI) / `Secret`; sin credenciales en el repositorio.

## Consecuencias
(+) Portabilidad y alineación con el reto. (−) Costo base de AKS + gestionados; el Bicep usa SKUs mínimos
(dev/test) y debe revisarse para producción (alta disponibilidad zonal, réplicas de lectura, redes privadas).
(−) **La URL pública no se puede producir sin una suscripción Azure**; se entrega todo lo necesario para
desplegar con un script (`deploy/azure/deploy.sh`).
