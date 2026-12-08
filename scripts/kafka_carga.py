#!/usr/bin/env python3
"""
Publica eventos de prueba en el tópico Kafka pedidos.eventos (por defecto 5000).
Solo usa la biblioteca estándar de Python 3: los eventos se envían con kafka-console-producer
dentro del contenedor del broker (docker compose exec), así que no hay que instalar nada.

Cada pedido genera PEDIDO_CREADO y, en parte de ellos, PEDIDO_ENTREGADO o PEDIDO_CANCELADO.
La clave del mensaje es el pedidoId: todos los eventos de un pedido van a la misma partición
y se consumen en orden.

Lo consumen:
  - audit-service  (grupo audit-group)  -> tabla de auditoría y tópico audit.timeline
  - report-service (grupo report-group) -> KPIs de /api/reports/summary

Mientras corre, en Kafka UI (puerto 8080) -> Consumers se ve subir y bajar el lag de cada grupo.

Ejemplos (en la EC2, desde la carpeta del backend, donde está docker-compose.yml):
  python3 scripts/kafka_carga.py                      # 5000 eventos
  python3 scripts/kafka_carga.py --eventos 1000 --invalidos 5
  python3 scripts/kafka_carga.py --eventos 3 --simular
"""
import argparse
import json
import random
import subprocess
import sys
import time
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
SEPARADOR = "|"  # separa la clave del valor en cada línea para kafka-console-producer


def iso(fecha):
    return fecha.strftime("%Y-%m-%dT%H:%M:%S.%f")[:-3] + "Z"


def evento(pedido, tipo, estado_anterior, estado_nuevo, fecha):
    """PedidoEvent versión 2, igual al que publica orders-service."""
    return {
        "eventId": str(uuid.uuid4()),
        "tipo": tipo,
        "version": 2,
        "fecha": iso(fecha),
        "pedidoId": pedido["id"],
        "clienteId": "carga-prueba",
        "total": pedido["total"],
        "actor": {"usuarioId": "script-kafka", "rol": "TRABAJADOR"},
        "estadoAnterior": estado_anterior,
        "estadoNuevo": estado_nuevo,
        "items": pedido["items"],
        "canal": "SCRIPT",
        "comuna": pedido["comuna"],
        "sucursalId": "SUC-01",
    }


def generar(total_eventos):
    """Devuelve (clave, json) hasta completar exactamente total_eventos."""
    base = datetime.now(timezone.utc)
    lineas = []
    while len(lineas) < total_eventos:
        nombre, categoria, precio = random.choice(PRODUCTOS)
        cantidad = random.randint(1, 4)
        pedido = {
            "id": str(uuid.uuid4()),
            "total": precio * cantidad,
            "comuna": random.choice(COMUNAS),
            "items": [{"productoId": str(uuid.uuid4()), "nombre": nombre, "categoria": categoria,
                       "cantidad": cantidad, "precioUnitario": precio}],
        }
        creado = base - timedelta(minutes=random.randint(30, 600))
        lineas.append((pedido["id"], evento(pedido, "PEDIDO_CREADO", None, "CREADO", creado)))
        destino = random.random()
        if destino < 0.6 and len(lineas) < total_eventos:
            # Entregado entre 10 y 90 minutos después: alimenta el lead time de report-service
            entregado = creado + timedelta(minutes=random.randint(10, 90))
            lineas.append((pedido["id"], evento(pedido, "PEDIDO_ENTREGADO", "DESPACHADO", "ENTREGADO", entregado)))
        elif destino < 0.75 and len(lineas) < total_eventos:
            cancelado = creado + timedelta(minutes=random.randint(1, 20))
            lineas.append((pedido["id"], evento(pedido, "PEDIDO_CANCELADO", "CREADO", "CANCELADO", cancelado)))
    return [(clave, json.dumps(valor, ensure_ascii=False)) for clave, valor in lineas]


def main():
    sys.stdout.reconfigure(encoding="utf-8")  # tildes y ñ correctas también en Windows
    parser = argparse.ArgumentParser(description="Carga de eventos de prueba en Kafka.")
    parser.add_argument("--eventos", type=int, default=5000, help="eventos válidos (por defecto 5000)")
    parser.add_argument("--invalidos", type=int, default=0,
                        help="mensajes malformados; tras 3 reintentos terminan en el DLT pedidos.eventos.*.dlt")
    parser.add_argument("--topico", default="pedidos.eventos")
    parser.add_argument("--servicio", default="kafka", help="servicio de docker compose donde corre el broker")
    parser.add_argument("--simular", action="store_true", help="solo muestra los eventos, no los envía")
    args = parser.parse_args()

    lineas = generar(args.eventos)
    lineas += [(f"invalido-{i}", '{"eventId":null,"tipo":"EVENTO_INVALIDO"}') for i in range(args.invalidos)]
    texto = "".join(f"{clave}{SEPARADOR}{valor}\n" for clave, valor in lineas)

    if args.simular:
        sys.stdout.write(texto)
        print(f"(simulación: {len(lineas)} mensajes, nada enviado)")
        return

    comando = [
        "docker", "compose", "exec", "-T", args.servicio,
        "kafka-console-producer",
        "--bootstrap-server", "kafka:29092,kafka-2:29092,kafka-3:29092",
        "--topic", args.topico,
        "--producer-property", "acks=all",
        "--property", "parse.key=true",
        "--property", f"key.separator={SEPARADOR}",
    ]
    inicio = time.time()
    resultado = subprocess.run(comando, input=texto.encode("utf-8"))
    if resultado.returncode != 0:
        sys.exit("kafka-console-producer falló: ejecuta el script desde la carpeta del docker-compose.yml.")
    segundos = time.time() - inicio
    print(f"{len(lineas)} mensajes publicados en {args.topico} en {segundos:.1f} s "
          f"({args.eventos} válidos, {args.invalidos} inválidos).")
    print("Revisa el consumer lag en Kafka UI -> Consumers (audit-group, report-group).")


if __name__ == "__main__":
    main()
