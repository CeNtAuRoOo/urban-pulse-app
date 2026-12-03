#!/usr/bin/env python3
"""Inspección sin cuerpos y reproducción manual de UN mensaje, conservando el UUID original."""
import json
import os
import sys
import pika

mode = sys.argv[1] if len(sys.argv) == 2 else ""
if mode not in ("inspect", "replay-one"):
    raise SystemExit("Uso: python scripts/dlq.py inspect|replay-one")
parameters = pika.ConnectionParameters(host=os.environ.get("RABBITMQ_HOST", "localhost"),
    port=int(os.environ.get("RABBITMQ_PORT", "5673")), virtual_host=os.environ.get("RABBITMQ_VHOST", "urbanpulse"),
    credentials=pika.PlainCredentials(os.environ["RABBITMQ_ADMIN_USER"], os.environ["RABBITMQ_ADMIN_PASSWORD"]),
    blocked_connection_timeout=10, socket_timeout=5)
with pika.BlockingConnection(parameters) as connection:
    channel = connection.channel()
    state = channel.queue_declare(queue="urbanpulse.audit.dlq", passive=True)
    print(f"DLQ pendientes: {state.method.message_count}")
    method, properties, body = channel.basic_get(queue="urbanpulse.audit.dlq", auto_ack=False)
    if method:
        try:
            data = json.loads(body)
            print(f"Evento: {data.get('id', '(sin UUID)')}; versión: {data.get('schemaVersion', '(ausente)')}")
        except (ValueError, AttributeError):
            print("Mensaje no interpretable; cuerpo omitido.")
        if mode == "replay-one":
            channel.confirm_delivery()
            # Se retiran cabeceras de transporte x-death, nunca se modifica el contenido.
            channel.basic_publish(exchange="urbanpulse.audit", routing_key="audit.v1", mandatory=True, body=body,
                properties=pika.BasicProperties(content_type="application/json", delivery_mode=2, message_id=properties.message_id))
            channel.basic_ack(method.delivery_tag)
            print("Reenvío confirmado; ACK de la copia en DLQ. Verificar resultado del consumidor.")
        else:
            channel.basic_nack(method.delivery_tag, requeue=True)
