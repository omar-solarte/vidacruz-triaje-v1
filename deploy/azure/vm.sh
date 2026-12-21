#!/usr/bin/env bash
# Despliegue de bajo costo en Azure: UNA VM con docker compose + Caddy (HTTPS). Pensado para cubrirse con el credito
# de la cuenta gratuita. Ver docs/despliegue-azure-vm.md.
#
#   ENV_FILE=/ruta/a/.env ./deploy/azure/vm.sh up        # crea todo y despliega (imprime la URL)
#   ./deploy/azure/vm.sh stop                            # desasigna la VM: deja de cobrar computo (la URL se conserva)
#   ./deploy/azure/vm.sh start                           # la vuelve a encender
#   ./deploy/azure/vm.sh destroy                         # borra TODO el grupo de recursos (costo cero)
#
# Variables: RG (vidacruz-demo-rg) LOCATION (swedencentral) SIZE (Standard_B2as_v2) VM_NAME (vidacruz-vm)
# Los secretos (OPENAI_API_KEY) se leen de ENV_FILE y viajan solo por SSH a la VM; este script nunca los imprime.
set -euo pipefail

RG="${RG:-vidacruz-demo-rg}"
LOCATION="${LOCATION:-swedencentral}"
SIZE="${SIZE:-Standard_B2as_v2}"          # 2 vCPU, 8 GB, x86, serie economica "burstable"
VM_NAME="${VM_NAME:-vidacruz-vm}"
ADMIN="azureuser"
RAIZ="$(cd "$(dirname "$0")/../.." && pwd)"

az account show >/dev/null 2>&1 || { echo "Ejecute primero: az login --use-device-code" >&2; exit 1; }

dominio() { az network public-ip show -g "$RG" -n "${VM_NAME}PublicIP" --query dnsSettings.fqdn -o tsv; }
ip() { az network public-ip show -g "$RG" -n "${VM_NAME}PublicIP" --query ipAddress -o tsv; }
ssh_cmd() { ssh -o StrictHostKeyChecking=accept-new -o ConnectTimeout=20 "$ADMIN@$(ip)" "$@"; }

regla_ssh() {   # abre/cierra SSH solo para la IP publica de quien ejecuta
  case "$1" in
    abrir)
      local mi_ip; mi_ip="$(curl -fsS https://api.ipify.org)"
      az network nsg rule create -g "$RG" --nsg-name "${VM_NAME}NSG" -n ssh-temporal --priority 900 \
        --access Allow --protocol Tcp --destination-port-ranges 22 --source-address-prefixes "$mi_ip" >/dev/null ;;
    cerrar)
      az network nsg rule delete -g "$RG" --nsg-name "${VM_NAME}NSG" -n ssh-temporal >/dev/null 2>&1 || true ;;
  esac
}

case "${1:-}" in
  up)
    : "${ENV_FILE:?Defina ENV_FILE con la ruta del .env (OPENAI_API_KEY, LLM_*)}"
    [ -f "$ENV_FILE" ] || { echo "No existe ENV_FILE" >&2; exit 1; }
    SUFIJO="$(az account show --query id -o tsv | cut -c1-6)"
    LABEL="vidacruz-${SUFIJO}"

    echo "1/6 Grupo de recursos y proveedores"
    az group create -n "$RG" -l "$LOCATION" >/dev/null
    az provider register -n Microsoft.Compute --wait >/dev/null
    az provider register -n Microsoft.Network --wait >/dev/null

    echo "2/6 Maquina virtual ($SIZE en $LOCATION)"
    az vm create -g "$RG" -n "$VM_NAME" -l "$LOCATION" --size "$SIZE" --image Ubuntu2204 \
      --admin-username "$ADMIN" --generate-ssh-keys --public-ip-sku Standard \
      --public-ip-address-dns-name "$LABEL" --os-disk-size-gb 64 --storage-sku StandardSSD_LRS \
      --nsg "${VM_NAME}NSG" --nsg-rule NONE >/dev/null

    echo "3/6 Firewall: solo 80 y 443 (SSH temporal solo para su IP)"
    az network nsg rule create -g "$RG" --nsg-name "${VM_NAME}NSG" -n web --priority 1000 --access Allow \
      --protocol Tcp --destination-port-ranges 80 443 >/dev/null
    regla_ssh abrir

    echo "4/6 Docker en la VM"
    for i in $(seq 1 12); do ssh_cmd true 2>/dev/null && break; sleep 5; done
    ssh_cmd 'curl -fsSL https://get.docker.com | sudo sh >/dev/null 2>&1 && sudo usermod -aG docker $USER'

    echo "5/6 Codigo y configuracion (el .env nunca se muestra)"
    tar -C "$RAIZ" --exclude=.git --exclude=target --exclude=.env --exclude='*/target' -czf - . \
      | ssh_cmd 'rm -rf ~/app && mkdir -p ~/app && tar -xzf - -C ~/app'
    API_KEY_NUEVA="$(openssl rand -hex 16)"
    {
      grep -E '^(OPENAI_API_KEY|LLM_BASE_URL|LLM_CHAT_MODEL|LLM_EMBEDDING_MODEL)=' "$ENV_FILE" || true
      echo "API_KEY=$API_KEY_NUEVA"
      echo "DOMINIO=$(dominio)"
    } | ssh_cmd 'umask 077 && cat > ~/app/.env'

    echo "6/6 Levantando el sistema (construir las imagenes tarda varios minutos)"
    ssh_cmd 'cd ~/app && sudo docker compose -f docker-compose.yml -f deploy/azure/compose.vm.yml --env-file .env up --build -d'
    regla_ssh cerrar
    echo
    echo "Listo: https://$(dominio)"
    echo "API key de la demo (cabecera X-API-Key): $API_KEY_NUEVA"
    echo "Prueba:  API_KEY=$API_KEY_NUEVA TRIAGE_URL=https://$(dominio) ASISTENTE_URL=https://$(dominio) ALERTAS_URL=https://$(dominio) python3 scripts/smoke-test.py"
    ;;
  stop)    az vm deallocate -g "$RG" -n "$VM_NAME"; echo "VM desasignada: sin costo de computo." ;;
  start)   az vm start -g "$RG" -n "$VM_NAME"; echo "URL: https://$(dominio)" ;;
  destroy) az group delete -g "$RG" --yes --no-wait; echo "Borrando el grupo $RG (costo cero)." ;;
  *) sed -n '2,12p' "$0"; exit 1 ;;
esac
