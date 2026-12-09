#!/usr/bin/env python3
"""
Publica mensajes de prueba en RabbitMQ usando la API HTTP de RabbitMQ Management (puerto 15672).
Solo usa la biblioteca estándar de Python 3: no hay que instalar nada.

Flujos:
  pedidos   -> exchange pedidos360.events  (direct), routing key pedido.event
               -> cola pedidos360.audit.queue          -> audit-service
               -> cola pedidos360.notificaciones.queue -> report-service
  catalogo  -> exchange pedidos360.catalog (topic),  routing key producto.creado|actualizado|eliminado
               -> cola pedidos360.catalog.audit.queue  -> audit-service

Con --invalidos N se envían además N mensajes malformados: el consumidor los rechaza
(4 intentos) y RabbitMQ los mueve a la DLQ de su cola (pedidos360.audit.dlq,
pedidos360.notificaciones.dlq o pedidos360.catalog.dlq), donde quedan registrados con log.error.

Ejemplos (en la EC2, desde la carpeta del backend):
  python3 scripts/rabbit_publicar.py --flujo pedidos --cantidad 100
  python3 scripts/rabbit_publicar.py --flujo catalogo --cantidad 20 --invalidos 3
  python3 scripts/rabbit_publicar.py --flujo pedidos --cantidad 0 --invalidos 1 --simular
"""
import argparse
import base64
import json
import random
import sys
import urllib.error
import urllib.request
import uuid
from datetime import datetime, timedelta, timezone

PRODUCTOS = [
    ("Café en grano", "Bebidas", 4990),
    ("Té verde", "Bebidas", 2500),
    ("Croissant", "Panadería", 1800),
    ("Sándwich de pollo", "Comida", 4200),
    ("Jugo natural", "Bebidas", 2900),
    ("Brownie", "Postres", 2200),
]
COMUNAS = ["Providencia", "Santiago", "Ñuñoa", "Las Condes", "Maipú"]


def ahora_iso(desfase_segundos=0):
    fecha = datetime.now(timezone.utc) + timedelta(seconds=desfase_segundos)
    return fecha.strftime("%Y-%m-%dT%H:%M:%S.%f")[:-3] + "Z"


def evento_pedido():
    """PedidoEvent versión 2, igual al que genera orders-service."""
    nombre, categoria, precio = random.choice(PRODUCTOS)
    cantidad = random.randint(1, 4)
    return {
        "eventId": str(uuid.uuid4()),
        "tipo": "PEDIDO_CREADO",
        "version": 2,
        "fecha": ahora_iso(),
        "pedidoId": str(uuid.uuid4()),
        "clienteId": "carga-prueba",
        "total": precio * cantidad,
        "actor": {"usuarioId": "script-rabbit", "rol": "CLIENTE"},
        "estadoAnterior": None,
        "estadoNuevo": "CREADO",
        "items": [{"productoId": str(uuid.uuid4()), "nombre": nombre, "categoria": categoria,
                   "cantidad": cantidad, "precioUnitario": precio}],
        "canal": "SCRIPT",
        "comuna": random.choice(COMUNAS),
        "sucursalId": "SUC-01",
    }


def evento_producto():
    """ProductoEvent, igual al que genera catalog-service."""
    nombre, categoria, precio = random.choice(PRODUCTOS)
    tipo = random.choice(["PRODUCTO_CREADO", "PRODUCTO_ACTUALIZADO", "PRODUCTO_ELIMINADO"])
    return {
        "eventId": str(uuid.uuid4()),
        "tipo": tipo,
        "fecha": ahora_iso(),
        "productoId": str(uuid.uuid4()),
        "nombre": nombre,
        "categoria": categoria,
        "precio": precio,
        "usuarioId": "script-rabbit",
    }


def mensaje_invalido():
    """Rompe la validación del consumidor: sin eventId y con un tipo desconocido."""
    return {"eventId": None, "tipo": "EVENTO_INVALIDO", "nota": "mensaje de prueba para la DLQ"}


def publicar(api, usuario, clave, exchange, routing_key, cuerpo):
    url = f"{api}/api/exchanges/%2F/{exchange}/publish"
    datos = json.dumps({
        "properties": {"content_type": "application/json", "delivery_mode": 2},
        "routing_key": routing_key,
        "payload": json.dumps(cuerpo, ensure_ascii=False),
        "payload_encoding": "string",
    }).encode("utf-8")
    peticion = urllib.request.Request(url, data=datos, method="POST")
    peticion.add_header("Content-Type", "application/json")
    credenciales = base64.b64encode(f"{usuario}:{clave}".encode()).decode()
    peticion.add_header("Authorization", f"Basic {credenciales}")
    with urllib.request.urlopen(peticion, timeout=10) as respuesta:
        # routed=true significa que algún binding llevó el mensaje a una cola
        return json.loads(respuesta.read()).get("routed", False)


def main():
    sys.stdout.reconfigure(encoding="utf-8")  # tildes y ñ correctas también en Windows
    parser = argparse.ArgumentParser(description="Publica mensajes de prueba en RabbitMQ.")
    parser.add_argument("--flujo", choices=["pedidos", "catalogo"], default="pedidos")
    parser.add_argument("--cantidad", type=int, default=10, help="mensajes válidos (por defecto 10)")
    parser.add_argument("--invalidos", type=int, default=0, help="mensajes malformados que deben terminar en la DLQ")
    parser.add_argument("--api", default="http://localhost:15672", help="URL de RabbitMQ Management")
    parser.add_argument("--usuario", default="admin")
    parser.add_argument("--clave", default="admin")
    parser.add_argument("--simular", action="store_true", help="solo muestra los mensajes, no los envía")
    args = parser.parse_args()

    if args.flujo == "pedidos":
        exchange = "pedidos360.events"
        validos = [("pedido.event", evento_pedido()) for _ in range(args.cantidad)]
        invalidos = [("pedido.event", mensaje_invalido()) for _ in range(args.invalidos)]
    else:
        exchange = "pedidos360.catalog"
        validos = []
        for _ in range(args.cantidad):
            evento = evento_producto()
            validos.append(("producto." + evento["tipo"].split("_", 1)[1].lower(), evento))
        invalidos = [("producto.creado", mensaje_invalido()) for _ in range(args.invalidos)]

    mensajes = validos + invalidos
    if args.simular:
        for routing_key, cuerpo in mensajes:
            print(f"{exchange} [{routing_key}] {json.dumps(cuerpo, ensure_ascii=False)}")
        print(f"(simulación: {len(validos)} válidos y {len(invalidos)} inválidos, nada enviado)")
        return

    enviados = sin_ruta = 0
    try:
        for routing_key, cuerpo in mensajes:
            if publicar(args.api, args.usuario, args.clave, exchange, routing_key, cuerpo):
                enviados += 1
            else:
                sin_ruta += 1
    except urllib.error.HTTPError as error:
        sys.exit(f"RabbitMQ respondió {error.code}: revisa usuario/clave o que exista el exchange {exchange}.")
    except urllib.error.URLError as error:
        sys.exit(f"No se pudo conectar a {args.api}: {error.reason}")

    print(f"Exchange {exchange}: {enviados} mensajes enrutados a sus colas "
          f"({len(validos)} válidos, {len(invalidos)} inválidos).")
    if sin_ruta:
        print(f"Atención: {sin_ruta} mensajes no llegaron a ninguna cola (¿falta el binding?).")
    if invalidos:
        servicios = "audit-service report-service" if args.flujo == "pedidos" else "audit-service"
        print(f"Los inválidos aparecerán en la DLQ en unos segundos: "
              f"docker compose logs {servicios} | grep -i dlq | tail")


if __name__ == "__main__":
    main()
