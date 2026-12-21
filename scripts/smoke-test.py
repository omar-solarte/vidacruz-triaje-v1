#!/usr/bin/env python3
"""Prueba de humo de extremo a extremo contra el sistema completo (docker compose o un despliegue).

Recorre el flujo real entre los tres servicios (REST + Kafka + Redis + PostgreSQL) y falla con codigo != 0 si algo no se cumple.
Solo usa la biblioteca estandar de Python.

  docker compose up --build -d --wait
  python3 scripts/smoke-test.py                       # sin LLM: el asistente puede estar en modo degradado
  python3 scripts/smoke-test.py --requiere-llm        # exige respuesta real del asistente (necesita OPENAI_API_KEY)
  DEMO_SLA_NO_URGENTE_2=PT20S docker compose up -d --build   # y luego, para probar el escalamiento:
  python3 scripts/smoke-test.py --escalamiento

  python3 scripts/smoke-test.py --publico --escalamiento   # contra la URL publica del despliegue (SMOKE_URL=http://IP)

Variables: API_KEY (por defecto local-dev-only-key), TRIAGE_URL, ASISTENTE_URL, ALERTAS_URL; SMOKE_URL fija las tres a la vez
(un ingress unico). Con --publico no se usan /actuator ni /prometheus, que el ingress no expone.
"""
import argparse, json, os, sys, time, urllib.error, urllib.request, uuid

KEY = os.environ.get("API_KEY", "local-dev-only-key")
_UNICA = os.environ.get("SMOKE_URL", "").rstrip("/")
TRIAGE = _UNICA or os.environ.get("TRIAGE_URL", "http://localhost:8081")
ASISTENTE = _UNICA or os.environ.get("ASISTENTE_URL", "http://localhost:8082")
ALERTAS = _UNICA or os.environ.get("ALERTAS_URL", "http://localhost:8083")

resultados = []


def http(metodo, url, cuerpo=None, key=KEY):
    datos = json.dumps(cuerpo).encode() if cuerpo is not None else None
    cab = {"Content-Type": "application/json"}
    if key:
        cab["X-API-Key"] = key
    req = urllib.request.Request(url, data=datos, method=metodo, headers=cab)
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            texto = r.read().decode()
            return r.status, (json.loads(texto) if texto.startswith(("{", "[")) else texto)
    except urllib.error.HTTPError as e:
        texto = e.read().decode()
        try:
            return e.code, json.loads(texto)
        except ValueError:
            return e.code, texto


def comprobar(nombre, condicion, detalle=""):
    resultados.append((nombre, bool(condicion), detalle))
    print(f"  {'OK   ' if condicion else 'FALLO'} {nombre}" + (f"  -> {detalle}" if detalle and not condicion else ""))
    return bool(condicion)


def esperar(nombre, funcion, segundos=45, cada=1.0):
    """Reintenta hasta que funcion() sea verdadera (consistencia eventual via Kafka)."""
    fin = time.time() + segundos
    ultimo = None
    while time.time() < fin:
        try:
            ultimo = funcion()
            if ultimo:
                return comprobar(nombre, True)
        except Exception as e:  # servicio aun no listo, reintentar
            ultimo = repr(e)
        time.sleep(cada)
    return comprobar(nombre, False, f"no se cumplio en {segundos}s (ultimo: {ultimo})")


def paciente(nombre, fc, pas, pad, spo2, temp, dolor, gcs, queja):
    return {"nombreCompleto": nombre, "edad": 45, "frecuenciaCardiaca": fc, "presionSistolica": pas,
            "presionDiastolica": pad, "spo2": spo2, "temperatura": temp, "dolor": dolor, "gcs": gcs, "quejaPrincipal": queja}


def vista():
    estado, cuerpo = http("GET", f"{ASISTENTE}/asistente/estado-urgencias")
    return cuerpo if estado == 200 else {"totalActivos": -1, "porNivel": {}}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--escalamiento", action="store_true",
                    help="prueba el escalamiento por SLA (requiere DEMO_SLA_NO_URGENTE_2 corto en el compose)")
    ap.add_argument("--publico", action="store_true",
                    help="solo rutas publicas del ingress (sin /actuator ni metricas); para el despliegue en Azure")
    ap.add_argument("--requiere-llm", action="store_true", help="falla si el asistente esta en modo degradado")
    a = ap.parse_args()
    sufijo = uuid.uuid4().hex[:6]

    print("1. Salud de los servicios")
    if a.publico:
        # Por el ingress solo se ve la API de negocio: un 404 del paciente inexistente prueba que triage responde (y usa BD)
        esperar("triage responde (404 de paciente inexistente)",
                lambda: http("GET", f"{TRIAGE}/triage/pacientes/{uuid.uuid4()}")[0] == 404, 180)
        esperar("asistente responde (vista de urgencias 200)", lambda: http("GET", f"{ASISTENTE}/asistente/estado-urgencias")[0] == 200, 180)
        esperar("alertas responde (recientes 200)", lambda: http("GET", f"{ALERTAS}/alertas/recientes")[0] == 200, 180)
    else:
        for nombre, url in (("triage", TRIAGE), ("asistente", ASISTENTE), ("alertas", ALERTAS)):
            esperar(f"{nombre}: readiness 200", lambda u=url: http("GET", u + "/actuator/health/readiness", key=None)[0] == 200, 90)

    print("2. Seguridad y validacion")
    comprobar("sin API key -> 401", http("POST", f"{TRIAGE}/triage/pacientes", paciente("x", 70, 115, 75, 99, 36.5, 0, 15, "x"), key=None)[0] == 401)
    estado, cuerpo = http("POST", f"{TRIAGE}/triage/pacientes", paciente("Ana", 70, 115, 75, 105, 36.5, 0, 15, "x"))
    comprobar("SpO2 = 105 -> 400 indicando el campo spo2", estado == 400 and any(e.get("campo") == "spo2" for e in cuerpo.get("errores", [])), str(cuerpo)[:150])

    print("3. Registro, clasificacion y ciclo de vida (triage)")
    antes = vista()
    estado, p = http("POST", f"{TRIAGE}/triage/pacientes", paciente(f"Smoke Critico {sufijo}", 130, 180, 110, 97, 36.8, 8, 15, "Dolor toracico"))
    comprobar("E1 -> 201 CRITICO, SLA 5 min", estado == 201 and p.get("nivel") == "CRITICO" and p.get("slaMinutos") == 5, str(p)[:150])
    pid = p.get("id")
    estado, d = http("GET", f"{TRIAGE}/triage/pacientes/{pid}")
    comprobar("GET paciente -> REGISTRADO", estado == 200 and d.get("estado") == "REGISTRADO")
    comprobar("REGISTRADO -> EN_CONSULTA -> 200", http("PATCH", f"{TRIAGE}/triage/pacientes/{pid}/estado", {"estado": "EN_CONSULTA"})[0] == 200)
    comprobar("EN_CONSULTA -> EN_CONSULTA -> 409", http("PATCH", f"{TRIAGE}/triage/pacientes/{pid}/estado", {"estado": "EN_CONSULTA"})[0] == 409)
    comprobar("auditoria sin DELETE (404/405)", http("DELETE", f"{TRIAGE}/triage/pacientes/{pid}/auditoria")[0] in (404, 405))

    print("4. Vista de urgencias via Kafka -> Redis (asistente)")
    base = antes["porNivel"].get("CRITICO", 0)
    esperar("el paciente critico aparece en la vista", lambda: vista()["porNivel"].get("CRITICO", 0) >= base + 1)
    comprobar("EN_CONSULTA -> ALTA -> 200", http("PATCH", f"{TRIAGE}/triage/pacientes/{pid}/estado", {"estado": "ALTA"})[0] == 200)
    esperar("el paciente sale de la vista tras el alta", lambda: vista()["porNivel"].get("CRITICO", 0) <= base)

    print("5. Auditoria")
    estado, aud = http("GET", f"{TRIAGE}/triage/pacientes/{pid}/auditoria")
    tipos = [e.get("tipoEvento") for e in aud] if isinstance(aud, list) else []
    comprobar("auditoria: REGISTRO, ENTRADA_CONSULTA, ALTA en orden", tipos == ["REGISTRO", "ENTRADA_CONSULTA", "ALTA"], str(tipos))

    print("6. Asistente clinico (RAG)")
    estado, r = http("POST", f"{ASISTENTE}/asistente/consulta",
                     {"pregunta": "¿Cuánto puedo bajar la presión en la primera hora en una crisis hipertensiva?"})
    if estado == 200:
        comprobar("respuesta con cita a PROTO-001", any(f.get("protocolo") == "PROTO-001" for f in r.get("fuentes", [])), str(r)[:150])
        estado2, r2 = http("POST", f"{ASISTENTE}/asistente/consulta", {"pregunta": "¿Cuál es el tratamiento de primera línea para la diabetes tipo 2?"})
        comprobar("sin protocolo: sin fuentes y sin inventar", estado2 == 200 and r2.get("fuentes") == [], str(r2)[:150])
    elif estado == 503 and not a.requiere_llm:
        comprobar("modo degradado: 503 claro (sin LLM)", isinstance(r, dict) and r.get("status") == 503, str(r)[:150])
    else:
        comprobar("asistente respondio", False, f"HTTP {estado} {str(r)[:150]}")

    if a.escalamiento:
        print("7. Escalamiento por SLA y alerta (alert-service)")
        estado, q = http("POST", f"{TRIAGE}/triage/pacientes", paciente(f"Smoke Recetas {sufijo}", 70, 115, 75, 99, 36.4, 0, 15, "Renovacion de recetario"))
        qid = q.get("id")
        comprobar("nivel 5 NO_URGENTE_2 registrado", estado == 201 and q.get("nivel") == "NO_URGENTE_2")
        esperar("el monitor escala al paciente vencido", lambda: http("GET", f"{TRIAGE}/triage/pacientes/{qid}")[1].get("escalado") is True, 90)
        estado, aud = http("GET", f"{TRIAGE}/triage/pacientes/{qid}/auditoria")
        tipos = [e.get("tipoEvento") for e in aud] if isinstance(aud, list) else []
        comprobar("auditoria incluye ESCALAMIENTO una sola vez", tipos.count("ESCALAMIENTO") == 1, str(tipos))
        esperar("alert-service recibio la alerta del escalamiento",
                lambda: any(x.get("pacienteId") == qid for x in http("GET", f"{ALERTAS}/alertas/recientes")[1]), 60)

    if not a.publico:
        print("8. Observabilidad")
        estado, m = http("GET", f"{TRIAGE}/actuator/prometheus", key=None)
        comprobar("metricas Prometheus: triage_clasificacion_total", estado == 200 and "triage_clasificacion_total" in str(m))

    fallos = [r for r in resultados if not r[1]]
    print(f"\n{len(resultados) - len(fallos)}/{len(resultados)} comprobaciones correctas")
    sys.exit(1 if fallos else 0)


main()
