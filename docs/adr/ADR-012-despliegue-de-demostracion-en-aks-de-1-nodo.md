# ADR-012 · Despliegue de demostración en AKS de 1 nodo (overlay `demo`)

* **Estado:** Aceptada. **Complementa** a [ADR-009](ADR-009-plataforma-de-despliegue-azure.md) (destino de producción), no la reemplaza.

## Contexto
El enunciado pide "URL de la aplicación desplegada en Azure ... **más los manifests de Kubernetes / IaC utilizados para el despliegue**". La URL debe salir, por tanto, de desplegar los
manifests entregados. ADR-009 define AKS con servicios gestionados (2 nodos, Redis, Event Hubs, PostgreSQL gestionado), cuyo costo no es asumible para una demostración sin gastar dinero real.
La cuenta gratuita de Azure da 200 USD durante 30 días; el nivel gratuito permanente no cubre Kafka, Redis y PostgreSQL 24/7.

## Opciones
| Opción | A favor | En contra |
|---|---|---|
| AKS completo del ADR-009 | Igual a producción | 2 nodos + Redis + Event Hubs + PostgreSQL gestionados: consume el crédito en pocos días |
| Una VM con `docker compose` | Lo más barato y simple | **No ejecuta los manifests entregados**: lo desplegado no sería lo que el enunciado pide entregar |
| Container Apps + PostgreSQL gratuito | Casi sin costo | Kafka y Redis no tienen nivel gratuito; el tramo gratuito no alcanza 24/7; tampoco usa los manifests |
| **AKS de 1 nodo con overlay `demo`** (elegida) | Despliega exactamente los manifests del repo; costo acotado y reversible; reproducible por el evaluador | Sin HA ni persistencia; el overlay y los scripts son nuevos y se ejecutan por primera vez |

## Decisión
* **IaC:** `deploy/azure/main-demo.bicep` (ACR Basic + AKS con plano de control gratuito y **1 nodo**, NetworkPolicy activa, ingress gestionado por el add-on *app routing*). Bicep y no Terraform: es
  nativo de Azure, no requiere estado externo y cumple "IaC"; Terraform no aporta aquí.
* **Manifests:** la base de `deploy/k8s` más el overlay `demo` (PostgreSQL, Redis y Kafka dentro del clúster; 1 réplica por servicio; sin HPA/PDB; ingress por IP; SLA del nivel 5 de 20 s solo en la demo;
  una NetworkPolicy que deja a los servicios llegar a los datos; Redis con contraseña).
* **Automatización:** `deploy/azure/deploy-demo.sh` (`up`, `status`, `stop`, `start`, `destroy`). Secretos generados en un archivo temporal 0600 y nunca impresos, salvo la API key de la demo.
* **Verificación:** `scripts/smoke-test.py --publico --escalamiento` contra la URL pública.
* **Control de costo:** `stop` apaga el clúster, `destroy` borra el grupo de recursos, alerta de presupuesto y límite de gasto en OpenAI.
* La VM con `docker compose` ([`despliegue-azure-vm.md`](../despliegue-azure-vm.md), `deploy/azure/vm.sh`) se conserva solo como **respaldo** si AKS no estuviera disponible; no cumple por sí sola el entregable.

## Consecuencias
(+) La URL pública proviene de los manifests e IaC entregados; el evaluador puede repetirlo. (+) Un solo comando y un solo comando de verificación. (−) **No es alta disponibilidad**: un nodo, un Kafka,
un PostgreSQL sin persistencia; si el pod o el nodo reinician, se pierden los datos. (−) HTTP por IP, sin TLS. (+) Ejecutado y verificado en Azure el 2026-12-21 (`eastus2`, 20/20 en la prueba de humo pública); los fallos del primer despliegue están en la guía. El camino a producción sigue siendo ADR-009; el código no cambia entre ambos (solo configuración).
