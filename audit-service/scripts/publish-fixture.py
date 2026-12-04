#!/usr/bin/env python3
"""Publicador AMQP sintético. Requiere pika; no ofrece login ni modifica el backend."""
import json
import os
import sys
from pathlib import Path
import pika

if len(sys.argv) != 2:
    raise SystemExit("Uso: python scripts/publish-fixture.py docs/examples/report-created.json")
body = Path(sys.argv[1]).read_bytes()
event = json.loads(body)
parameters = pika.ConnectionParameters(
    host=os.environ.get("RABBITMQ_HOST", "localhost"),
    port=int(os.environ.get("RABBITMQ_PORT", "5673")),
    virtual_host=os.environ.get("RABBITMQ_VHOST", "urbanpulse"),
    credentials=pika.PlainCredentials(os.environ["RABBITMQ_PRODUCER_USER"], os.environ["RABBITMQ_PRODUCER_PASSWORD"]),
    blocked_connection_timeout=10, socket_timeout=5,
)
with pika.BlockingConnection(parameters) as connection:
    channel = connection.channel()
    channel.confirm_delivery()
    channel.basic_publish(exchange="urbanpulse.audit", routing_key="audit.v1", mandatory=True, body=body,
        properties=pika.BasicProperties(content_type="application/json", delivery_mode=2, message_id=event.get("id")))
print("Publicación confirmada por RabbitMQ; verificar almacenamiento en la API.")
