# ADR-008 · Autenticación por API key y gestión de secretos

* **Estado:** Aceptada

## Contexto
El reto pide autenticación básica (JWT o API key) y ninguna credencial hardcodeada. Los consumidores son
sistemas internos (recepción, herramientas médicas), no usuarios finales con login.

## Decisión
* **API key** en cabecera `X-API-Key` validada por un `WebFilter`/`ServerAuthenticationConverter` de Spring Security
  WebFlux. Cada servicio lee sus claves de una variable de entorno (`*_API_KEYS`, lista separada por comas ⇒
  rotación sin downtime: se agrega la nueva, se migran clientes, se retira la vieja).
* Comparación en **tiempo constante** (`MessageDigest.isEqual` sobre SHA-256 de ambas) para evitar *timing attacks*.
* Sin clave / clave inválida ⇒ `401` `problem+json`. Solo `/actuator/health/**` queda abierto (probes);
  `/actuator/prometheus` se protege por `NetworkPolicy`/ingress interno.
* Secretos (API keys, `OPENAI_API_KEY`, contraseñas BD/Redis): variables de entorno ⇒ en K8s, `Secret`
  alimentado desde **Azure Key Vault** (CSI Secrets Store). Repositorio solo contiene `.env.example`.
* Los valores por defecto de `docker-compose` (`local-dev-only-*`) son marcadores explícitos para
  desarrollo local; los manifests de Azure **no** tienen defaults.

## Por qué no JWT
JWT aporta identidad por usuario y expiración, pero exige un IdP (Entra ID) y gestión de claims/roles que el
reto no define. Con M2M interno, API key rotatable es más simple y igual de segura si se transporta por TLS.
Evolución: validación de JWT de Entra ID con `spring-security-oauth2-resource-server` (cambio localizado en la
cadena de seguridad, el resto del código no cambia).

## Otras medidas
Validación de entrada estricta (Bean Validation), límite de tamaño de body (256 KB), `ProblemDetail` sin trazas,
contenedores no-root con FS de solo lectura, dependencias fijadas por BOM, sin `latest`.

## Consecuencias
(−) Sin identidad por usuario en la auditoría (la auditoría registra el cambio, no el actor): limitación
declarada; con JWT se añadiría `actor` a `auditoria_clinica`.
