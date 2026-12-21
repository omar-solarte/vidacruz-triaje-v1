# ADR-006 · RF-06: canal, formato y tecnología de las alertas de escalamiento

* **Estado:** Aceptada · Requerimiento deliberadamente abierto: aquí van decisión **y supuestos**.

## Supuestos explícitos
1. Quien debe reaccionar es un **equipo** (jefe de sala / médico de turno), no una persona concreta: no hay
   directorio de guardias en el alcance.
2. Una alerta de escalamiento es **urgente pero no de vida inmediata por sí sola** (el paciente ya está en la
   sala): se necesita entrega en segundos, confirmable, sin infraestructura telefónica.
3. VidaCruz opera sobre Azure y probablemente ya usa Microsoft Teams (supuesto; Slack es compatible por formato).
4. Los datos de salud no deben viajar a canales de mensajería de terceros más de lo necesario.

## Opciones
| Canal | A favor | En contra |
|---|---|---|
| Email (SMTP/ACS Email) | Universal | Lento de leer; ruido; spam |
| SMS / voz (Azure Communication Services, Twilio) | Despierta a alguien | Coste, necesita directorio de guardias y números (fuera de alcance), PII |
| Push móvil | Inmediato | Requiere app cliente (no hay frontend) |
| **Webhook HTTP a chat (Teams/Slack)** | Sin app propia; el equipo ya está ahí; payload JSON simple; reintentable | Depende de la disponibilidad del chat |
| **SSE `/alertas/stream`** | Pantallas de sala / dashboards en tiempo real sin infraestructura; sin PII persistida | Solo clientes conectados |
| PagerDuty/Opsgenie | Escalamiento de guardias maduro | Licencia; sobre-ingeniería para el reto |

## Decisión
Servicio `alert-service` que consume `paciente_escalado` y entrega por **dos canales detrás de un puerto
`AlertChannel`**:
1. **Webhook** (`ALERT_WEBHOOK_URL`, por variable de entorno): `POST` JSON compatible con Teams/Slack
   (`{"text": "...", ...}` más campos estructurados). Con `Retry` exponencial (3) + `CircuitBreaker`.
2. **SSE** `GET /alertas/stream`: difusión en tiempo real a pantallas de sala.
Si no hay webhook configurado, queda el canal **log estructurado** (`alertas.log`) para que la demo local funcione.
Añadir SMS/ACS es un nuevo adaptador sin tocar el resto.

**Formato:** *"🚨 ESCALAMIENTO · Nivel CRITICO · paciente 7b0c… superó el SLA de 5 min (esperando 7 min). Ver:
GET /triage/pacientes/7b0c…"*. **Sin nombre ni signos vitales** (minimización): el receptor autorizado abre el
detalle en `triage-service` con su API key.

**Entrega:** *at-least-once* + deduplicación por `eventId` en Redis (`SET alertas:dedupe:{eventId} NX EX 86400`)
⇒ efecto *exactly-once-ish* para el humano que lee el chat. Offset se confirma tras entregar (o agotar
reintentos y registrar el fallo con métrica `alertas_entregadas_total{resultado="fallida"}`).

## Consecuencias
(+) Cero acoplamiento con triage; (+) canales extensibles; (+) PII mínima.
(−) Sin acuse de recibo humano ni re-escalamiento si nadie atiende (evolución: PagerDuty/ACS + `acknowledge`).
(−) Un mensaje con solo `pacienteId` obliga a un clic extra: trade-off consciente privacidad vs. ergonomía.
