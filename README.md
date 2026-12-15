# UrbanPulse

UrbanPulse permite comunicar problemas urbanos y seguir su tramitación municipal. Cada reporte ciudadano conserva sus datos, fotografías y revisiones. La incidencia agrupa los reportes del mismo problema y conserva la ubicación operativa y la prioridad. La API permite asignar tareas, aceptar el trabajo, documentar la ejecución y verificar el cierre. El backend ofrece también identidad, catálogos, Mapas y consulta de activos urbanos. El cliente Expo y los escenarios k6 requieren adaptación al contrato de reportes.

## Desarrollo local

Prepara `backend/.env.development` y `frontend/.env` según la [guía de desarrollo](docs/development.md). Si ya los tenías, añade la configuración local de auditoría. Desde la raíz en PowerShell:

```powershell
if (!(Test-Path .env)) { Copy-Item audit-service/.env.example .env }
docker compose config --quiet
docker compose up --build
```

El [Compose habitual](compose.yaml) arranca Expo con recarga en http://localhost:8888, backend en 8080, Audit Service en 8081, Mailpit en 9999, PostgreSQL/PostGIS, PostgreSQL de auditoría y RabbitMQ. El seed carga 10.000 reportes en 9.999 incidencias. Prueba Mis reportes con `demo.citizen@urbanpulse.test` y Auditoría con `demo.auditor@urbanpulse.test` (contraseña local `demo-password`). La publicación inicial en segundo plano puede tardar varios minutos.

Detén con `docker compose stop`. Los datos del dominio, auditoría y broker persisten juntos. Para empezar con datos nuevos usa otro proyecto con los puertos libres. Las plantillas son solo para desarrollo local.

## Proyecto

La [segunda entrega de auditoría](audit-service/docs/integration.md) conecta el backend con Audit Service mediante Outbox y RabbitMQ. Incluye autorización delegada, rol `AUDITOR`, historial por reporte y panel de consulta. El [ensayo integrado](compose.audit-integration.yaml) usa el JAR y almacenamiento inactivo. El [modo independiente](compose.audit.yaml) usa un doble HTTP. Ambos son alternativas para pruebas. [Resultados y límites](audit-service/docs/verification-integration.md).

- [Documentación](docs/README.md) y [contrato API](docs/api/README.md).
- [Cobertura de RF01–RF26](docs/pending.md#trazabilidad-de-requisitos) y [pendientes](docs/pending.md).
- [Contribución](CONTRIBUTING.md), [seguridad](SECURITY.md) e [historial de cambios](CHANGELOG.md).
