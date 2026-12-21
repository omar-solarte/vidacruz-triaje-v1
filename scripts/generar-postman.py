#!/usr/bin/env python3
"""Genera docs/api/vidacruz.postman_collection.json (con una comprobacion por peticion) a partir de docs/api/openapi.yaml.
Uso: python3 scripts/generar-postman.py   (requiere PyYAML)"""
import json, yaml
d = yaml.safe_load(open("docs/api/openapi.yaml", encoding="utf-8"))

def req(nombre, metodo, ruta, body=None, query=None, tests=None, desc=""):
    u = {"raw": "{{baseUrl}}" + ruta, "host": ["{{baseUrl}}"], "path": ruta.strip("/").split("/")}
    if query:
        u["query"] = [{"key": k, "value": v} for k, v in query.items()]
        u["raw"] += "?" + "&".join(f"{k}={v}" for k, v in query.items())
    r = {"method": metodo, "header": [{"key": "Content-Type", "value": "application/json"}] if body else [], "url": u, "description": desc}
    if body:
        r["body"] = {"mode": "raw", "raw": json.dumps(body, ensure_ascii=False, indent=2)}
    it = {"name": nombre, "request": r}
    if tests:
        it["event"] = [{"listen": "test", "script": {"type": "text/javascript", "exec": tests}}]
    return it

e1 = d["paths"]["/triage/pacientes"]["post"]["requestBody"]["content"]["application/json"]["example"]
ok = lambda c: [f"pm.test('{c}', () => pm.response.to.have.status({c}));"]
t_reg = ["pm.test('201 y nivel CRITICO', () => { pm.response.to.have.status(201); pm.expect(pm.response.json().nivel).to.eql('CRITICO'); });",
         "pm.collectionVariables.set('pacienteId', pm.response.json().id);"]
sin_key = req("Sin API key (401)", "GET", "/triage/pacientes/{{pacienteId}}", tests=ok(401))
sin_key["request"]["auth"] = {"type": "noauth"}
items = [
    {"name": "1. Triage", "item": [
        req("Registrar paciente crítico (E1)", "POST", "/triage/pacientes", e1, tests=t_reg, desc="Clasifica CRITICO, SLA 5 min. Guarda el id en {{pacienteId}}."),
        req("Registrar con datos inválidos (400)", "POST", "/triage/pacientes", {**e1, "edad": 300}, tests=ok(400)),
        req("Consultar paciente", "GET", "/triage/pacientes/{{pacienteId}}", tests=ok(200)),
        req("Pasar a EN_CONSULTA", "PATCH", "/triage/pacientes/{{pacienteId}}/estado", {"estado": "EN_CONSULTA"}, tests=ok(200)),
        req("Transición inválida (409)", "PATCH", "/triage/pacientes/{{pacienteId}}/estado", {"estado": "REGISTRADO"}, tests=ok(409)),
        req("Dar de alta", "PATCH", "/triage/pacientes/{{pacienteId}}/estado", {"estado": "ALTA"}, tests=ok(200)),
        req("Auditoría del paciente", "GET", "/triage/pacientes/{{pacienteId}}/auditoria", tests=ok(200)),
        req("Reporte de operación", "GET", "/triage/reportes/operacion", query={"desde": "2026-12-01T00:00:00Z", "hasta": "2026-12-31T00:00:00Z"}, tests=ok(200)),
    ]},
    {"name": "2. Asistente", "item": [
        req("Vista de urgencias", "GET", "/asistente/estado-urgencias", tests=ok(200)),
        req("Consulta con protocolo (cita PROTO)", "POST", "/asistente/consulta", {"pregunta": "¿Cuáles son las medidas iniciales ante una crisis hipertensiva?"},
            tests=["pm.test('200 con fuentes', () => { pm.response.to.have.status(200); pm.expect(pm.response.json().fuentes.length).to.be.above(0); });"]),
        req("Consulta sin protocolo (no inventa)", "POST", "/asistente/consulta", {"pregunta": "¿Cuál es el tratamiento de primera línea para la diabetes tipo 2?"},
            tests=["pm.test('200 sin fuentes', () => { pm.response.to.have.status(200); pm.expect(pm.response.json().fuentes.length).to.eql(0); });"]),
    ]},
    {"name": "3. Alertas", "item": [req("Alertas recientes", "GET", "/alertas/recientes", tests=ok(200))]},
    {"name": "4. Seguridad", "item": [sin_key]},
]
col = {"info": {"name": "VidaCruz Urgencias", "schema": "https://schema.getpostman.com/json/collection/v2.1.0/collection.json",
                "description": "Pegue su clave en la variable apiKey y use 'Run collection': cada petición trae su comprobación."},
       "auth": {"type": "apikey", "apikey": [{"key": "key", "value": "X-API-Key"}, {"key": "value", "value": "{{apiKey}}"}, {"key": "in", "value": "header"}]},
       "variable": [{"key": "baseUrl", "value": "http://vidacruz-triaje.eastus2.cloudapp.azure.com"}, {"key": "apiKey", "value": ""}, {"key": "pacienteId", "value": ""}],
       "item": items}
json.dump(col, open("docs/api/vidacruz.postman_collection.json", "w", encoding="utf-8"), ensure_ascii=False, indent=2)
print("colección generada:", sum(len(i["item"]) for i in items), "peticiones")
