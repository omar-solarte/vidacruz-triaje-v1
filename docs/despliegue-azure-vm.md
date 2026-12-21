# Despliegue de respaldo en Azure (una VM)

> **Solo respaldo.** El despliegue de demostración principal es el AKS de 1 nodo ([`despliegue-azure-demo.md`](despliegue-azure-demo.md)), porque el enunciado pide una URL
> producida por los manifests de Kubernetes / IaC entregados y esta VM ejecuta `docker compose`, no esos manifests. Se conserva por si AKS no estuviera disponible.

Alternativa a AKS ([`despliegue-azure.md`](despliegue-azure.md)) pensada para **dejar una URL pública funcionando sin gastar dinero real**: una sola VM con el mismo
`docker compose` ya probado, más Caddy para HTTPS. Se cubre con el crédito de 200 USD (30 días) de una cuenta Azure nueva; al agotarse o vencer, Azure suspende los
servicios si no se pasa a "pago por uso".

## Requisitos
Azure CLI con sesión (`az login --use-device-code`), `ssh`, `curl`, `openssl` y un `.env` con `OPENAI_API_KEY` (y opcionalmente `LLM_*`).

## Uso
```bash
ENV_FILE=/ruta/a/.env ./deploy/azure/vm.sh up      # crea la VM, el firewall, instala Docker, sube el código y levanta todo
./deploy/azure/vm.sh stop                          # desasigna la VM: sin costo de cómputo (el disco cuesta centavos)
./deploy/azure/vm.sh start
./deploy/azure/vm.sh destroy                       # borra todo: costo cero
```
Al terminar imprime la URL (`https://vidacruz-xxxxxx.swedencentral.cloudapp.azure.com`) y una **API key nueva** para la demo. Luego se puede validar con
`scripts/smoke-test.py` apuntando a esa URL (el propio script imprime el comando).

## Diagrama del despliegue
```mermaid
flowchart LR
  U["Evaluador / médico<br/>navegador o curl"] -- "HTTPS 443<br/>X-API-Key" --> FW

  subgraph AZ["Azure · grupo de recursos vidacruz-demo-rg · swedencentral"]
    FW{{"NSG: solo 80 y 443<br/>(SSH temporal, solo IP del operador)"}}
    subgraph VM["VM Standard_B2as_v2 · Ubuntu 22.04 · docker compose"]
      CAD["Caddy<br/>TLS Let's Encrypt<br/>/triage · /asistente · /alertas"]
      TRI["triage-service"]
      ASI["assistant-service"]
      ALE["alert-service"]
      K{{"Kafka<br/>triaje.eventos"}}
      PG[("PostgreSQL<br/>volumen")]
      R[("Redis<br/>AOF + volumen")]
    end
  end

  OAI[["OpenAI API<br/>chat + embeddings"]]

  FW --> CAD
  CAD --> TRI
  CAD --> ASI
  CAD --> ALE
  TRI --> PG
  TRI -- "outbox" --> K
  K --> ASI
  K --> ALE
  ASI --> R
  ALE --> R
  ASI -- "HTTPS saliente" --> OAI
```
Los servicios solo se comunican por Kafka (igual que en [`01-arquitectura.md`](01-arquitectura.md)); lo único que cambia respecto a local es Caddy y el firewall.
Decisión y alternativas: [ADR-012](adr/ADR-012-despliegue-de-demostracion-en-aks-de-1-nodo.md).

## Qué crea
| Recurso | Detalle |
|---|---|
| VM | `Standard_B2as_v2` (2 vCPU, 8 GB, x86) en `swedencentral`, Ubuntu 22.04, disco de 64 GB. Elegida porque es la serie económica disponible sin restricciones en la cuenta consultada |
| Firewall | Solo 80 y 443. SSH se abre solo para la IP de quien despliega durante la instalación y se cierra al terminar |
| Proxy | Caddy con certificado Let's Encrypt; solo enruta `/triage`, `/asistente` y `/alertas` (no expone `/actuator`, Kafka ni los puertos 8081-8083) |

## Costo y control
* Con la VM encendida 24/7 el costo estimado es de decenas de dólares al mes (precio no verificado; consúltelo en la calculadora de Azure), cubierto por el crédito.
* Apague con `stop` cuando no haya evaluación y use `destroy` al terminar.
* Cree una alerta de presupuesto (Cost Management → Budgets) de 1 USD como aviso extra.
* La clave de OpenAI se paga aparte: ponga un límite de gasto mensual en su cuenta de OpenAI.

## Límites declarados
* **Sin alta disponibilidad:** una sola VM, un solo nodo de Kafka y de PostgreSQL (con volumen). Es una demostración, no producción.
* Sin limitación de peticiones por IP (Caddy estándar no la trae); la protección es la API key.
* El script **no se ha ejecutado todavía**: solo se validó su sintaxis y el compose combinado.
