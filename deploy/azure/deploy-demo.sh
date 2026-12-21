#!/usr/bin/env bash
# Despliegue de DEMOSTRACION en Azure: AKS de 1 nodo + ACR con los manifests reales (deploy/k8s/overlays/demo). ADR-012.
# Requisitos: az (con sesion: az login), kubectl, docker. Guia: docs/despliegue-azure-demo.md
#
#   ENV_FILE=/ruta/.env ./deploy/azure/deploy-demo.sh up      # crea todo, despliega, espera y prueba (imprime la URL)
#   ./deploy/azure/deploy-demo.sh status                      # pods y URL
#   ./deploy/azure/deploy-demo.sh stop | start                # apaga/enciende el cluster (sin costo de computo mientras esta apagado)
#   ./deploy/azure/deploy-demo.sh destroy                     # borra TODO (costo cero)
#
# Variables: LOCATION (eastus2) NODE_SIZE (Standard_D2s_v7) RG (vidacruz-demo-rg) TAG (sha de git)
#            ENV_FILE o OPENAI_API_KEY (sin clave, el asistente queda en modo degradado: 503 claro)
# Los secretos se generan aqui, viajan por archivo temporal 0600 (no por argumentos de proceso) y nunca se imprimen,
# salvo la API key de la DEMO, que es la que se entrega para probar.
set -euo pipefail

cd "$(dirname "$0")/../.."
LOCATION="${LOCATION:-eastus2}"            # verificado; otras regiones pueden no tener capacidad o no aceptar clientes nuevos
NODE_SIZE="${NODE_SIZE:-Standard_D2s_v7}"  # 2 vCPU y 8 GB; verificado en eastus2
RG="${RG:-vidacruz-demo-rg}"
TAG="${TAG:-$(git rev-parse --short HEAD 2>/dev/null || echo 1.0.0)}"
NS=urgencias
export KUBECONFIG="${KUBECONFIG_DEMO:-$HOME/.kube/vidacruz-demo}"

az account show >/dev/null 2>&1 || { echo "Ejecute primero: az login --use-device-code" >&2; exit 1; }
SUB4="$(az account show --query id -o tsv | tr -d '-' | cut -c1-4)"
PREFIX="${PREFIX:-vidacruz${SUB4}}"        # 12 caracteres max; el ACR es global, el sufijo evita choques
ACR="${PREFIX}acr"
AKS="${PREFIX}-aks"

necesita() { command -v "$1" >/dev/null 2>&1 || { echo "Falta '$1'. $2" >&2; exit 1; }; }

url() {
  local ip; ip="$(kubectl -n "$NS" get ingress urgencias -o jsonpath='{.status.loadBalancer.ingress[0].ip}' 2>/dev/null || true)"
  [ -n "$ip" ] && echo "http://$ip"
}

case "${1:-}" in
  up)
    necesita kubectl "Instale con: az aks install-cli"
    necesita docker "Se usa para construir las 3 imagenes"
    ENV_FILE="${ENV_FILE:-}"
    if [ -z "${OPENAI_API_KEY:-}" ] && [ -n "$ENV_FILE" ] && [ -f "$ENV_FILE" ]; then
      OPENAI_API_KEY="$(grep -E '^OPENAI_API_KEY=' "$ENV_FILE" | head -1 | cut -d= -f2- || true)"
    fi
    [ -n "${OPENAI_API_KEY:-}" ] || echo "AVISO: sin OPENAI_API_KEY; el asistente respondera 503 (modo degradado)."

    echo "1/7 Proveedores y grupo de recursos ($RG en $LOCATION)"
    for p in Microsoft.ContainerService Microsoft.ContainerRegistry Microsoft.Compute Microsoft.Network; do
      az provider register -n "$p" --wait >/dev/null
    done
    az group create -n "$RG" -l "$LOCATION" >/dev/null

    echo "2/7 Infraestructura (Bicep): ACR + AKS de 1 nodo $NODE_SIZE (puede tardar ~5-8 min)"
    az deployment group create -g "$RG" -f deploy/azure/main-demo.bicep \
      -p prefix="$PREFIX" nodeVmSize="$NODE_SIZE" >/dev/null

    echo "3/7 Imagenes (docker build + push a $ACR)"
    az acr login -n "$ACR" >/dev/null
    for m in triage-service assistant-service alert-service; do
      if az acr repository show-tags -n "$ACR" --repository "vidacruz/$m" -o tsv 2>/dev/null | grep -qx "$TAG"; then
        echo "   $m:$TAG ya esta en el registro"
      else
        docker build -q -t "$ACR.azurecr.io/vidacruz/$m:$TAG" --build-arg MODULE="$m" . >/dev/null
        docker push -q "$ACR.azurecr.io/vidacruz/$m:$TAG" >/dev/null
        echo "   $m:$TAG publicada"
      fi
    done

    echo "4/7 Credenciales del cluster ($KUBECONFIG)"
    mkdir -p "$(dirname "$KUBECONFIG")"
    az aks get-credentials -g "$RG" -n "$AKS" --file "$KUBECONFIG" --overwrite-existing >/dev/null

    echo "5/7 Secretos"
    kubectl create namespace "$NS" --dry-run=client -o yaml | kubectl apply -f - >/dev/null
    if kubectl -n "$NS" get secret urgencias-secrets >/dev/null 2>&1 && [ -z "${ROTAR_SECRETOS:-}" ]; then
      echo "   urgencias-secrets ya existe (se conserva; ROTAR_SECRETOS=1 para regenerar)"
    else
      TMP="$(umask 077; mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
      ( umask 077
        {
          echo "API_KEY=$(openssl rand -hex 24)"
          echo "TRIAGE_DB_PASSWORD=$(openssl rand -hex 16)"
          echo "REDIS_PASSWORD=$(openssl rand -hex 16)"
          echo "OPENAI_API_KEY=${OPENAI_API_KEY:-}"
          echo "KAFKA_SASL_JAAS_CONFIG="
          echo "ALERT_WEBHOOK_URL="
        } > "$TMP/secrets.env" )
      kubectl -n "$NS" create secret generic urgencias-secrets --from-env-file="$TMP/secrets.env" \
        --dry-run=client -o yaml | kubectl apply -f - >/dev/null
      rm -rf "$TMP"
    fi

    echo "   Ingress gestionado a 1 replica (por defecto reserva 2 x 500m de CPU y no cabe en un nodo de 2 vCPU)"
    for i in $(seq 1 30); do kubectl get nginxingresscontroller default >/dev/null 2>&1 && break; sleep 10; done
    kubectl patch nginxingresscontroller default --type merge -p '{"spec":{"scaling":{"minReplicas":1,"maxReplicas":1}}}' >/dev/null
    echo "6/7 Manifests (kustomize overlay demo) con imagenes $TAG"
    W="$(mktemp -d)"; cp -r deploy/k8s "$W/"; mkdir -p "$W/k8s/overlays/run"
    {
      echo "apiVersion: kustomize.config.k8s.io/v1beta1"; echo "kind: Kustomization"
      echo "resources: [../demo]"; echo "images:"
      for m in triage-service assistant-service alert-service; do
        echo "  - {name: vidacruz/$m, newName: \"$ACR.azurecr.io/vidacruz/$m\", newTag: \"$TAG\"}"
      done
    } > "$W/k8s/overlays/run/kustomization.yaml"
    kubectl apply -k "$W/k8s/overlays/run" >/dev/null
    rm -rf "$W"
    for d in postgres redis kafka; do
      kubectl -n "$NS" rollout status "deploy/$d" --timeout=600s
    done
    # Los servicios arrancaron a la vez que los datos y pudieron fallar (p. ej. Flyway sin PostgreSQL): se reinician ya con los datos listos
    kubectl -n "$NS" rollout restart deploy/triage-service deploy/assistant-service deploy/alert-service >/dev/null
    for d in triage-service assistant-service alert-service; do
      kubectl -n "$NS" rollout status "deploy/$d" --timeout=600s
    done

    echo "7/7 Esperando la IP publica del ingress"
    for i in $(seq 1 60); do U="$(url || true)"; [ -n "$U" ] && break; sleep 10; done
    [ -n "${U:-}" ] || { echo "El ingress no obtuvo IP; revise: kubectl -n $NS get ingress" >&2; exit 1; }
    # Nombre DNS gratuito sobre la IP (<DNS_LABEL>.<region>.cloudapp.azure.com): la URL se conserva aunque se recree el cluster
    DNS_LABEL="${DNS_LABEL:-vidacruz-triaje}"
    MC="$(az aks show -g "$RG" -n "$AKS" --query nodeResourceGroup -o tsv)"
    PIP="$(az network public-ip list -g "$MC" --query "[?ipAddress=='${U#http://}'].name | [0]" -o tsv)"
    if [ -n "$PIP" ] && az network public-ip update -g "$MC" -n "$PIP" --dns-name "$DNS_LABEL" >/dev/null 2>&1; then
      U="http://$DNS_LABEL.$LOCATION.cloudapp.azure.com"
    else
      echo "AVISO: no se pudo asignar el nombre DNS '$DNS_LABEL' (quiza ya esta en uso); se usa la IP."
    fi
    KEY="$(kubectl -n "$NS" get secret urgencias-secrets -o jsonpath='{.data.API_KEY}' | base64 -d)"
    echo
    echo "Listo: $U"
    echo "API key de la demo (cabecera X-API-Key): $KEY"
    echo "Prueba:  API_KEY=$KEY SMOKE_URL=$U python3 scripts/smoke-test.py --publico --escalamiento"
    ;;
  status)  kubectl -n "$NS" get pods,ingress; echo "URL: $(url || echo 'sin IP aun')" ;;
  stop)    az aks stop -g "$RG" -n "$AKS"; echo "Cluster apagado: sin costo de computo (los datos de la demo se pierden: no hay persistencia)." ;;
  start)   az aks start -g "$RG" -n "$AKS"; az aks get-credentials -g "$RG" -n "$AKS" --file "$KUBECONFIG" --overwrite-existing >/dev/null
           echo "Cluster encendido. Los pods arrancan de nuevo; URL: $(url || echo 'pendiente')" ;;
  destroy) az group delete -n "$RG" --yes --no-wait; echo "Borrando el grupo $RG (costo cero)." ;;
  *) sed -n '2,13p' "$0"; exit 1 ;;
esac
