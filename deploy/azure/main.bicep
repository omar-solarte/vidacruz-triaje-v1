// Infraestructura minima (dev/test) para VidaCruz Urgencias en Azure. ADR-009.
// NOTA: SKUs minimos; para produccion habilitar HA zonal, redes privadas (Private Link) y backups geo-redundantes.
targetScope = 'resourceGroup'

@description('Prefijo corto y unico (3-12 caracteres, minusculas y numeros)')
@minLength(3)
@maxLength(12)
param prefix string

param location string = resourceGroup().location

@description('Usuario administrador de PostgreSQL')
param pgAdminUser string = 'triage'

@secure()
@description('Password del administrador de PostgreSQL (pasar por parametro seguro / Key Vault, nunca en el repo)')
param pgAdminPassword string

var acrName = '${prefix}acr'
var aksName = '${prefix}-aks'
var pgName = '${prefix}-pg'
var redisName = '${prefix}-redis'
var ehNamespace = '${prefix}-eh'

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
  properties: {
    dnsPrefix: aksName
    agentPoolProfiles: [
      {
        name: 'system'
        count: 2
        vmSize: 'Standard_D2s_v5'
        mode: 'System'
        osType: 'Linux'
      }
    ]
    addonProfiles: {
      azureKeyvaultSecretsProvider: { enabled: true }
    }
    oidcIssuerProfile: { enabled: true }
    securityProfile: { workloadIdentity: { enabled: true } }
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

resource pg 'Microsoft.DBforPostgreSQL/flexibleServers@2023-12-01-preview' = {
  name: pgName
  location: location
  sku: { name: 'Standard_B1ms', tier: 'Burstable' }
  properties: {
    version: '16'
    administratorLogin: pgAdminUser
    administratorLoginPassword: pgAdminPassword
    storage: { storageSizeGB: 32 }
    backup: { backupRetentionDays: 7 }
  }
}

resource pgDb 'Microsoft.DBforPostgreSQL/flexibleServers/databases@2023-12-01-preview' = {
  parent: pg
  name: 'triage'
}

// Permite que los servicios de Azure (AKS por egress publico) lleguen a PostgreSQL. En produccion: VNet + Private Link.
resource pgFw 'Microsoft.DBforPostgreSQL/flexibleServers/firewallRules@2023-12-01-preview' = {
  parent: pg
  name: 'AllowAzureServices'
  properties: { startIpAddress: '0.0.0.0', endIpAddress: '0.0.0.0' }
}

resource redis 'Microsoft.Cache/redis@2023-08-01' = {
  name: redisName
  location: location
  properties: {
    sku: { name: 'Basic', family: 'C', capacity: 0 }
    enableNonSslPort: false
    minimumTlsVersion: '1.2'
  }
}

// Event Hubs expone un endpoint compatible con el protocolo Kafka (puerto 9093, SASL_SSL PLAIN)
resource eh 'Microsoft.EventHub/namespaces@2024-01-01' = {
  name: ehNamespace
  location: location
  sku: { name: 'Standard', tier: 'Standard', capacity: 1 }
  properties: { minimumTlsVersion: '1.2' }
}

resource topic 'Microsoft.EventHub/namespaces/eventhubs@2024-01-01' = {
  parent: eh
  name: 'triaje.eventos'
  properties: {
    partitionCount: 6
    messageRetentionInDays: 7
  }
}

output acrLoginServer string = acr.properties.loginServer
output aksName string = aks.name
output postgresHost string = pg.properties.fullyQualifiedDomainName
output redisHost string = redis.properties.hostName
output kafkaBootstrap string = '${eh.name}.servicebus.windows.net:9093'
