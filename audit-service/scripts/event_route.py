"""Metadatos mínimos para diagnóstico y enrutamiento; no registrar texto libre del mensaje."""
import json
from uuid import UUID


def envelope(body):
    try:
        data = json.loads(body)
        version = data["schemaVersion"]
        event_id = data["id"]
        if type(version) is not int or version not in (1, 2) or str(UUID(event_id)) != event_id:
            raise ValueError()
        return event_id, version
    except (ValueError, KeyError, TypeError, AttributeError, UnicodeError):
        return None


def publish(channel, body, properties):
    metadata = envelope(body)
    if not metadata:
        raise SystemExit("UUID o versión incompatible; no se ha enviado ni confirmado el mensaje.")
    event_id, version = metadata
    channel.confirm_delivery()
    properties.message_id = event_id
    channel.basic_publish(exchange="urbanpulse.audit", routing_key=f"audit.v{version}",
                          mandatory=True, body=body, properties=properties)
