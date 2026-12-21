#!/usr/bin/env bash
# Despliegue de punta a punta en Azure. Requisitos: az CLI logueado, docker, kubectl, kustomize (o kubectl -k).
# Uso: PREFIX=vidacruz1 LOCATION=eastus2 PG_ADMIN_PASSWORD='...' LLM_API_KEY='...' ./deploy/azure/deploy.sh
set -euo pipefail

: "${PREFIX:?defina PREFIX (3-12 caracteres)}"
: "${PG_ADMIN_PASSWORD:?defina PG_ADMIN_PASSWORD}"
: "${LLM_API_KEY:?defina LLM_API_KEY}"
LOCATION="${LOCATION:-eastus2}"
RG="${RG:-${PREFIX}-rg}"
TAG="${TAG:-$(git rev-parse --short HEAD 2>/dev/null || echo 1.0.0)}"
HOST="${HOST:?defina HOST (dominio publico o IP.nip.io del ingress)}"

az group create -n "$RG" -l "$LOCATION" >/dev/null
az deployment group create -g "$RG" -f deploy/azure/main.bicep \
  -p prefix="$PREFIX" pgAdminPassword="$PG_ADMIN_PASSWORD" >/dev/null

ACR="${PREFIX}acr"
az acr login -n "$ACR"
for m in triage-service assistant-service alert-service; do
  docker build -t "$ACR.azurecr.io/vidacruz/$m:$TAG" --build-arg MODULE="$m" .
  docker push "$ACR.azurecr.io/vidacruz/$m:$TAG"
done

az aks get-credentials -g "$RG" -n "${PREFIX}-aks" --overwrite-existing

# Ingress NGINX (si no existe)
helm upgrade --install ingress-nginx ingress-nginx --repo https://kubernetes.github.io/ingress-nginx \
  -n ingress-nginx --create-namespace >/dev/null

# Secretos (en produccion: Key Vault + CSI; aqui se crean directamente)
EH_CONN=$(az eventhubs namespace authorization-rule keys list -g "$RG" --namespace-name "${PREFIX}-eh" \
  -n RootManageSharedAccessKey --query primaryConnectionString -o tsv)
REDIS_KEY=$(az redis list-keys -g "$RG" -n "${PREFIX}-redis" --query primaryKey -o tsv)
API_KEY=$(openssl rand -hex 32)
kubectl create namespace urgencias --dry-run=client -o yaml | kubectl apply -f -
kubectl -n urgencias create secret generic urgencias-secrets \
  --from-literal=API_KEY="$API_KEY" \
  --from-literal=TRIAGE_DB_PASSWORD="$PG_ADMIN_PASSWORD" \
  --from-literal=REDIS_PASSWORD="$REDIS_KEY" \
  --from-literal=OPENAI_API_KEY="$LLM_API_KEY" \
  --from-literal=ALERT_WEBHOOK_URL="${ALERT_WEBHOOK_URL:-}" \
  --from-literal=KAFKA_SASL_JAAS_CONFIG="org.apache.kafka.common.security.plain.PlainLoginModule required username=\"\$ConnectionString\" password=\"$EH_CONN\";" \
  --dry-run=client -o yaml | kubectl apply -f -

# Parametriza el overlay azure sin modificar el repo
TMP=$(mktemp -d); cp -r deploy/k8s "$TMP/"
O="$TMP/k8s/overlays/azure/kustomization.yaml"
sed -i "s|<ACR>|$ACR|g; s|newTag: \"1.0.0\"|newTag: \"$TAG\"|g; s|<NAMESPACE>|${PREFIX}-eh|; s|<PG>|${PREFIX}-pg|g; s|<REDIS>|${PREFIX}-redis|; s|<HOST>|$HOST|g" "$O"
kubectl apply -k "$TMP/k8s/overlays/azure"
kubectl -n urgencias rollout status deploy/triage-service deploy/assistant-service deploy/alert-service --timeout=300s

echo "Listo. API key (guardela, no se vuelve a mostrar): $API_KEY"
echo "Pruebe: curl -H \"X-API-Key: \$API_KEY\" https://$HOST/triage/pacientes/<id>"
