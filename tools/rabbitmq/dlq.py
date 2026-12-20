#!/usr/bin/env python3
"""Inspección y recuperación manual de una copia concreta, sin mostrar su contenido."""
import argparse
import hashlib
import os

import pika

from event_route import envelope, publish

QUEUE = "urbanpulse.audit.dlq"


def handle(channel, expected=None):
    """Solo una coincidencia de UUID, versión y bytes permite confirmar la copia tras el envío."""
    method, _, body = channel.basic_get(queue=QUEUE, auto_ack=False)
    if not method:
        if expected is not None:
            raise SystemExit("La entrada diagnosticada ya no está disponible.")
        return
    metadata = envelope(body)
    digest = hashlib.sha256(body).hexdigest()
    if metadata:
        print(f"id={metadata[0]} version={metadata[1]} sha256={digest}")
    else:
        print(f"Mensaje no interpretable. sha256={digest}")
    if expected is None or not metadata or (*metadata, digest) != expected:
        channel.basic_nack(method.delivery_tag, requeue=True)
        if expected is not None:
            raise SystemExit("La cabecera no coincide con el diagnóstico. Inspeccione de nuevo.")
        return
    # Ante NACK, retorno mandatory o resultado incierto el cierre del canal devuelve la entrega sin ACK.
    publish(channel, body, pika.BasicProperties(content_type="application/json", delivery_mode=2))
    channel.basic_ack(method.delivery_tag)
    print("Reenvío confirmado por el broker. Verifique la persistencia del UUID en auditoría.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    actions = parser.add_subparsers(dest="action", required=True)
    actions.add_parser("status", help="Solo recuento pasivo, sin extraer mensajes")
    actions.add_parser("inspect", help="Obtener la referencia de la primera entrega y devolverla")
    replay = actions.add_parser("replay-one", help="Reenviar solo el mensaje ya diagnosticado")
    replay.add_argument("id")
    replay.add_argument("version", type=int, choices=(1, 2))
    replay.add_argument("sha256")
    args = parser.parse_args()
    parameters = pika.ConnectionParameters(
        host=os.environ.get("RABBITMQ_HOST", "localhost"),
        port=int(os.environ.get("RABBITMQ_PORT", "5673")),
        virtual_host=os.environ.get("RABBITMQ_VHOST", "urbanpulse"),
        credentials=pika.PlainCredentials(os.environ["RABBITMQ_ADMIN_USER"], os.environ["RABBITMQ_ADMIN_PASSWORD"]),
        blocked_connection_timeout=10, socket_timeout=5,
    )
    try:
        with pika.BlockingConnection(parameters) as connection:
            channel = connection.channel()
            state = channel.queue_declare(queue=QUEUE, passive=True)
            print(f"DLQ pendientes: {state.method.message_count}")
            if args.action == "inspect":
                handle(channel)
            elif args.action == "replay-one":
                handle(channel, (args.id, args.version, args.sha256))
    except pika.exceptions.AMQPError as error:
        raise SystemExit(f"Operación AMQP sin confirmar ({type(error).__name__}). Compruebe ambas colas.") from None


if __name__ == "__main__":
    main()
