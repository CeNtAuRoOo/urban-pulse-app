#!/usr/bin/env python3
"""Publicador AMQP sintético. Requiere pika; no ofrece login ni modifica el backend."""
from event_route import publish
import os
import sys
from pathlib import Path
import pika

if len(sys.argv) != 2:
    raise SystemExit("Uso: python tools/rabbitmq/publish-fixture.py docs/events/examples/report-created.json")
body = sys.stdin.buffer.read(32769) if sys.argv[1] == "-" else Path(sys.argv[1]).read_bytes()
parameters = pika.ConnectionParameters(
    host=os.environ.get("RABBITMQ_HOST", "localhost"),
    port=int(os.environ.get("RABBITMQ_PORT", "5673")),
    virtual_host=os.environ.get("RABBITMQ_VHOST", "urbanpulse"),
    credentials=pika.PlainCredentials(os.environ["RABBITMQ_PRODUCER_USER"], os.environ["RABBITMQ_PRODUCER_PASSWORD"]),
    blocked_connection_timeout=10, socket_timeout=5,
)
with pika.BlockingConnection(parameters) as connection:
    channel = connection.channel()
    publish(channel, body, pika.BasicProperties(content_type="application/json", delivery_mode=2))
print("Publicación confirmada por RabbitMQ; verificar almacenamiento en la API.")
