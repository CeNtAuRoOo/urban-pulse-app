# UrbanPulse

UrbanPulse permite comunicar problemas urbanos y seguir su tramitación municipal. Cada reporte ciudadano conserva sus datos, fotografías y revisiones. La incidencia agrupa los reportes del mismo problema y conserva la ubicación operativa y la prioridad. La API permite asignar tareas, aceptar el trabajo, documentar la ejecución y verificar el cierre. El backend ofrece también identidad, catálogos y Mapas. El [servicio de contexto](urban-context-service/README.md) ofrece activos, áreas y observaciones meteorológicas. El cliente Expo reúne estos recorridos en una [interfaz adaptada a cada cuenta](docs/development.md#recorridos-del-cliente), con bandejas de gestión, trabajo técnico y auditoría. [Pruebas k6 del backend](k6/README.md).

## Desarrollo local

Prepara las variables según la [guía de desarrollo](docs/development.md). Desde la raíz, en PowerShell 7, ejecuta

```powershell
./scripts/run.ps1 -Build
```

El [Compose habitual](compose.yaml) arranca Expo en http://localhost:8888, backend en 8080, Audit Service en 8081, contexto en 8083 con su propia base e ingesta, Mailpit en 9999, PostgreSQL/PostGIS, PostgreSQL de auditoría y RabbitMQ. El seed carga 10.000 reportes en 9.999 incidencias. Abre «Mis reportes» con `demo.citizen@urbanpulse.test` o «Auditoría» con `demo.auditor@urbanpulse.test`. Ambas cuentas usan la contraseña local `demo-password`. La publicación inicial en segundo plano puede tardar varios minutos. La descarga municipal en desarrollo requiere seleccionar fuentes expresamente. Integración usa un catálogo sintético.

Detén el entorno con `./scripts/run.ps1 -Action stop`. **Cada arranque de desarrollo crea volúmenes nuevos** para el dominio, auditoría y RabbitMQ. El catálogo y las observaciones de contexto se conservan en su propio volumen. Consulta los [modos de ejecución, pruebas y generación de documentación](scripts/README.md).

## Panel municipal y API

Para un laboratorio sintético separado usa `./scripts/run.ps1 -Mode integration -Build -Seed -Web` con los puertos libres. Tras el seed, abre [UrbanPulse](http://localhost:8888) con `demo.operator@urbanpulse.test` para consultar todo el municipio o con la [cuenta técnica](docs/development.md#recorridos-del-cliente) para ver el trabajo autorizado. El [panel](docs/design-docs/DD-007-dashboard-municipal.md) reúne indicadores, mapa y expedientes. La comparación de caché se ejecuta aparte con `./scripts/k6.ps1 -Suite dashboard -Observability`.

Desde otra consola, `./scripts/openapi.ps1 -Swagger` sirve [Swagger UI](http://127.0.0.1:8890/) con los tres contratos públicos hasta Ctrl+C. Consulta [cómo probar las operaciones](tools/openapi/README.md#probar-las-tres-api-con-swagger-ui) y la [matriz Twelve-Factor](docs/architecture.md#evaluación-twelve-factor).

## Observabilidad local

Los cuatro procesos emiten registros JSON a consola en INFO. Para ver tráfico, errores, JVM, Outbox, consumo de auditoría y estado del catálogo con datos sintéticos, deja libres los puertos de [integración](docs/development.md) y ejecuta

```powershell
./scripts/run.ps1 -Mode integration -Build -Seed -Observability
./scripts/run.ps1 -Mode integration -Action logs -Service backend -NoFollow
```

Abre [Grafana](http://127.0.0.1:3000/d/up-overview) y comprueba los [destinos de Prometheus](http://127.0.0.1:9090/targets). La [guía de observabilidad](docs/observability.md) explica el acceso local, el modo `-LogLevel DEBUG` y los indicadores. Al terminar, ejecuta `./scripts/run.ps1 -Mode integration -Action stop`. Omite `-Observability` para arrancar sin visores. La [comparación de rendimiento](docs/testing.md#observabilidad-y-rendimiento) utiliza el laboratorio independiente de `./scripts/k6.ps1 -Suite acceptance -Observability`.

## Proyecto

La [entrega de eventos](docs/architecture.md#entrega-de-eventos) conecta el backend con Audit Service mediante Outbox y RabbitMQ. Incluye autorización delegada, rol `AUDITOR`, historial por reporte y panel de consulta. Para probar la interfaz y las tres API con datos sintéticos, ejecuta `./scripts/run.ps1 -Mode integration -Seed -Web -Build` en un entorno libre. Este modo mantiene el almacenamiento de fotos inactivo. El modo `audit` usa un doble HTTP. Para reproducir las comprobaciones sin utilizar datos de desarrollo, sigue la [guía del backend](backend/README.md). [Pruebas integradas y resultados históricos](docs/testing.md#verificación-automática).

- [Documentación](docs/README.md), [API REST](docs/api/README.md), [eventos](docs/events/README.md) y [diagramas](docs/diagrams/README.md).
- [Pruebas](docs/testing.md) y [operación](docs/operations.md).
- [Cobertura de RF01–RF26](docs/pending.md#trazabilidad-de-requisitos) y [pendientes](docs/pending.md).
- [Contribución](CONTRIBUTING.md), [seguridad](SECURITY.md) e [historial de cambios](CHANGELOG.md).

## Licencia

El código propio se distribuye bajo la [licencia MIT](LICENSE). Las dependencias, imágenes y [datos de terceros](urban-context-service/README.md) conservan sus licencias y atribuciones.
