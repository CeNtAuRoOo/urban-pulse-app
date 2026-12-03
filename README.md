# UrbanPulse

UrbanPulse permite comunicar problemas urbanos y seguir su tramitación municipal. Cada reporte ciudadano conserva sus datos, fotografías y revisiones. La incidencia agrupa los reportes del mismo problema y conserva la ubicación operativa y la prioridad. El backend ofrece también identidad, catálogos, Mapas y consulta de activos urbanos. El cliente Expo y los escenarios k6 requieren adaptación al contrato de reportes.

## Desarrollo local

Desde la raíz, prepara las variables privadas del backend y el cliente según la [guía de desarrollo](docs/development.md). Arranca con `docker compose up --build`. El frontend queda en `http://localhost:8888`, la API en `http://127.0.0.1:8080/api/v1` y Mailpit en `http://localhost:9999`. La base de desarrollo contiene 10.000 reportes sintéticos agrupados en 9.999 incidencias y acepta `demo.citizen@urbanpulse.test` con `demo-password`. Al detener el contenedor PostgreSQL se pierden sus datos.

## Proyecto

El [microservicio de auditoría independiente](audit-service/README.md) tiene su propio `compose.audit.yaml`, contratos y pruebas. Esta primera entrega funciona con mensajes sintéticos y un doble HTTP de autorización en Compose. El backend ya ofrece el contrato interno de autenticación y contexto; la publicación de negocio y el frontend siguen pendientes.

- [Documentación](docs/README.md) y [contrato API](docs/api/README.md).
- [Requisitos y primera entrega funcional](docs/incidents-implementation-roadmap.md) y [pendientes](docs/pending.md).
- [Contribución](CONTRIBUTING.md), [seguridad](SECURITY.md) e [historial de cambios](CHANGELOG.md).
