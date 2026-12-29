# UrbanPulse Audit Service

El servicio recibe acontecimientos de RabbitMQ y los registra en su propia base PostgreSQL. Expone el historial autorizado por reporte, el registro general y sus estadísticas. El backend municipal conserva las decisiones de identidad y acceso.

## Ejecución local

Desde la raíz, ejecuta `./scripts/run.ps1 -Mode audit -Build` para trabajar con el doble de autorización. Usa `./scripts/run.ps1 -Mode backend -Build` para trabajar con el dominio y auditoría en desarrollo. Ese perfil también arranca [contexto urbano](../urban-context-service/README.md) y requiere su configuración local. [Configuración local](../docs/development.md) · [Comandos](../scripts/README.md).

[Dockerfile.dev](Dockerfile.dev) monta el código y utiliza Maven dentro del contenedor. [Dockerfile](Dockerfile) genera la imagen optimizada desde la raíz para incluir los ejemplos publicados en las pruebas del lector.

## Referencias

- [Arquitectura y entrega](../docs/architecture.md#entrega-de-eventos) y [ADR-019](../docs/adr/ADR-019-auditoria-integrada.md).
- [API pública](../docs/api/audit-service/openapi.yaml), [delegación interna](../docs/api/internal/openapi.yaml) y [contratos de eventos](../docs/events/README.md).
- [Pruebas automáticas](../docs/testing.md#verificación-automática) y [demostración manual sin dominio](../docs/operations.md#demostración-sin-dominio).
- [Sondas y diagnóstico](../docs/operations.md) y [recuperación de un mensaje](../docs/operations.md#cuarentena-y-reenvío-controlado).
