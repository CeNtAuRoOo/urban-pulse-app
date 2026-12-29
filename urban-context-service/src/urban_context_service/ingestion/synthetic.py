"""Conjunto sin red, exclusivo del entorno de integración."""

from .normalize import features
from .sources import snapshot


def sample(dataset: str):
    if dataset != "demo":
        raise ValueError("Solo se admite el conjunto sintético")
    rows = [
        {
            "type": "Feature",
            "id": i,
            "properties": {"nombre": f"Fuente de prueba {i:02}", "tipo": "Fuente"},
            "geometry": {"type": "Point", "coordinates": [-4.4214 + 0.0001 * i, 36.7213]},
        }
        for i in range(25)
    ]
    data = features({"type": "FeatureCollection", "features": rows}, "synthetic", 4326, "asset")
    return snapshot("demo", "synthetic", data)
