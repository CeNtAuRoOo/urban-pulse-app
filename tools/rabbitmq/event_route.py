"""Metadatos mínimos para diagnóstico y enrutamiento; no registrar texto libre del mensaje."""
import json
from uuid import UUID


def _unique_pairs(pairs):
    values = dict(pairs)
    if len(values) != len(pairs):
        raise ValueError("Duplicate JSON key")
    return values


def envelope(body):
    try:
        if len(body) > 32768:
            return None
        data = json.loads(body.decode("utf-8"), object_pairs_hook=_unique_pairs)
        version = data["schemaVersion"]
        event_id = data["id"]
        if (type(version) is not int or version not in (1, 2) or not isinstance(event_id, str)
                or str(UUID(event_id)) != event_id or UUID(event_id).version != 7):
            raise ValueError()
        return event_id, version
    except (ValueError, KeyError, TypeError, AttributeError, UnicodeError, RecursionError):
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
