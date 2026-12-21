// IaC minima del DESPLIEGUE DE DEMOSTRACION (ADR-012): un ACR y un AKS de 1 nodo. PostgreSQL, Redis y Kafka corren dentro del
// clúster (overlay k8s "demo"), por lo que no hay servicios gestionados de pago. Para produccion use main.bicep (ADR-009).
targetScope = 'resourceGroup'

@description('Prefijo corto y unico (3-12 caracteres, minusculas y numeros); el ACR es global, por eso debe ser unico')
@minLength(3)
@maxLength(12)
param prefix string

param location string = resourceGroup().location

@description('Tamano del unico nodo (>= 2 vCPU y 8 GB recomendado: Kafka, PostgreSQL, Redis y 3 servicios Spring). Cambie si su suscripcion no lo ofrece en la region')
param nodeVmSize string = 'Standard_D2s_v7'

var acrName = '${prefix}acr'
var aksName = '${prefix}-aks'

resource acr 'Microsoft.ContainerRegistry/registries@2023-07-01' = {
  name: acrName
  location: location
  sku: { name: 'Basic' }
  properties: { adminUserEnabled: false }
}

resource aks 'Microsoft.ContainerService/managedClusters@2024-05-01' = {
  name: aksName
  location: location
  identity: { type: 'SystemAssigned' }
  sku: { name: 'Base', tier: 'Free' }   // plano de control gratuito (sin SLA)
  properties: {
    dnsPrefix: aksName
    agentPoolProfiles: [
      {
        name: 'system'
        count: 1
        vmSize: nodeVmSize
        mode: 'System'
        osType: 'Linux'
        osDiskSizeGB: 64
        maxPods: 60
      }
    ]
    // Enforce de NetworkPolicy (la base deniega todo el ingreso por defecto)
    networkProfile: {
      networkPlugin: 'azure'
      networkPolicy: 'azure'
    }
    // Ingress NGINX gestionado por AKS (add-on app routing): sin helm ni manifests externos
    ingressProfile: {
      webAppRouting: { enabled: true }
    }
    // Workload Identity apagado EXPLICITAMENTE (omitir la propiedad no lo desactiva en un cluster existente): no se usa en la demo
    // y su webhook reserva 200m de CPU en un nodo de 2 vCPU
    oidcIssuerProfile: { enabled: true }   // Azure no permite desactivarlo una vez activo; no consume CPU
    securityProfile: { workloadIdentity: { enabled: false } }
  }
}

// AKS puede descargar imagenes del ACR
var acrPullRoleId = '7f951dda-4ed3-4680-a7ca-43fe172d538d'
resource acrPull 'Microsoft.Authorization/roleAssignments@2022-04-01' = {
  name: guid(acr.id, aks.id, acrPullRoleId)
  scope: acr
  properties: {
    principalId: aks.properties.identityProfile.kubeletidentity.objectId
    roleDefinitionId: subscriptionResourceId('Microsoft.Authorization/roleDefinitions', acrPullRoleId)
    principalType: 'ServicePrincipal'
  }
}

output acrName string = acr.name
output aksName string = aks.name
