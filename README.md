# UrbanPulse

UrbanPulse permite comunicar problemas urbanos y seguir su tramitación municipal. Cada reporte ciudadano conserva sus datos, fotografías y revisiones. La incidencia agrupa los reportes del mismo problema y conserva la ubicación operativa y la prioridad. La API permite asignar tareas, aceptar el trabajo, documentar la ejecución y verificar el cierre. El backend ofrece también identidad, catálogos y Mapas. El [servicio de contexto](urban-context-service/README.md) ofrece activos, áreas y observaciones meteorológicas. El cliente Expo reúne estos recorridos en una [interfaz adaptada a cada cuenta](docs/development.md#recorridos-del-cliente), con bandejas de gestión, trabajo técnico y auditoría. [Pruebas k6 del backend](k6/README.md).

## Desarrollo local

Prepara las variables según la [guía de desarrollo](docs/development.md). Desde la raíz, en PowerShell 7, ejecuta

```powershell
./scripts/run.ps1 -Build
```

El [Compose habitual](compose.yaml) arranca Expo en http://localhost:8888, backend en 8080, Audit Service en 8081, contexto en 8083 con su propia base e ingesta, Mailpit en 9999, PostgreSQL/PostGIS, PostgreSQL de auditoría y RabbitMQ. El seed carga 10.000 reportes en 9.999 incidencias. Abre «Mis reportes» con `demo.citizen@urbanpulse.test` o «Auditoría» con `demo.auditor@urbanpulse.test`. Ambas cuentas usan la contraseña local `demo-password`. La publicación inicial en segundo plano puede tardar varios minutos. La descarga municipal en desarrollo requiere seleccionar fuentes expresamente. Integración usa un catálogo sintético.

Detén el entorno con `./scripts/run.ps1 -Action stop`. **Cada arranque de desarrollo crea volúmenes nuevos** para el dominio, auditoría y RabbitMQ. El catálogo y las observaciones de contexto se conservan en su propio volumen. Consulta los [modos de ejecución, pruebas y generación de documentación](scripts/README.md).

## Proyecto

La [entrega de eventos](docs/architecture.md#entrega-de-eventos) conecta el backend con Audit Service mediante Outbox y RabbitMQ. Incluye autorización delegada, rol `AUDITOR`, historial por reporte y panel de consulta. Para probar la interfaz y las tres API con datos sintéticos, ejecuta `./scripts/run.ps1 -Mode integration -Seed -Web -Build` en un entorno libre. Este modo mantiene el almacenamiento de fotos inactivo. El modo `audit` usa un doble HTTP. Para reproducir las comprobaciones sin utilizar datos de desarrollo, sigue la [guía del backend](backend/README.md). [Pruebas integradas y resultados históricos](docs/testing.md#verificación-automática).

- [Documentación](docs/README.md), [API REST](docs/api/README.md), [eventos](docs/events/README.md) y [diagramas](docs/diagrams/README.md).
- [Pruebas](docs/testing.md) y [operación](docs/operations.md).
- [Cobertura de RF01–RF26](docs/pending.md#trazabilidad-de-requisitos) y [pendientes](docs/pending.md).
- [Contribución](CONTRIBUTING.md), [seguridad](SECURITY.md) e [historial de cambios](CHANGELOG.md).
