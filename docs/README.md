# Documentación de UrbanPulse

El backend publica la API 0.11.0. El aviso ciudadano se tramita como reporte y el expediente municipal agrupa los reportes del mismo problema. El [cliente Expo](development.md#recorridos-del-cliente) separa las bandejas de reportes, incidencias y trabajo técnico. Consulta [cómo se organiza](architecture.md#cliente-universal) y [cómo probarlo](testing.md#cliente-expo). Los escenarios k6 ejercitan el dominio y auditoría en un proyecto desechable. [Inventario REST](api/README.md) · [Adaptaciones aprobadas](pending.md#adaptaciones-aprobadas).

| Pregunta                            | Referencia                                                                                             |
| ----------------------------------- | ------------------------------------------------------------------------------------------------------ |
| ¿Cómo se consulta la carga municipal? | [Panel e indicadores](design-docs/DD-007-dashboard-municipal.md), [Swagger UI](../tools/openapi/README.md#probar-las-tres-api-con-swagger-ui) y [medición de la caché](../k6/README.md#caché-del-panel-municipal) |
| ¿Qué factores se han comprobado? | [Matriz de Twelve-Factor](architecture.md#evaluación-twelve-factor) |
| ¿Cómo se comunican los servicios? | [Contratos de eventos](events/README.md), [matriz de productores](events/producers.md) y [delegación HTTP](api/README.md#autorización-entre-servicios) |
| ¿Qué se comprueba y cómo se diagnostican los fallos? | [Pruebas y evidencia histórica](testing.md), [operación](operations.md) y [cuarentena](operations.md#cuarentena-y-reenvío-controlado) |
| ¿Dónde consulto los registros, métricas y resultados de k6? | [Guía de observabilidad](observability.md), [ADR-021](adr/ADR-021-observabilidad-local.md), [vista operativa](diagrams/sistema-observabilidad.mmd) y [comparación local](testing.md#observabilidad-y-rendimiento) |
| ¿Cómo se prueba Auditoría? | [Servicio independiente](../audit-service/README.md), [integración real](testing.md#verificación-automática) y [contratos](api/README.md#elegir-el-servicio-y-el-permiso) |
| ¿Qué se puede ejecutar?             | [Arquitectura](architecture.md), [modelo de dominio](domain-model.md) y [contrato HTTP](api/README.md) |
| ¿Cómo arranco y pruebo el sistema?  | [Comandos](../scripts/README.md), [desarrollo](development.md), [CI local del backend](../backend/README.md), [pruebas de carga](../k6/README.md) y [despliegue](deployment.md)        |
| ¿Qué decisiones explican el diseño? | [ADR](adr/README.md), [documentos de diseño](design-docs/README.md) y [diagramas](diagrams/README.md)  |
| ¿Qué queda por resolver? | [Registro de pendientes](pending.md) y [cobertura de RF01–RF26](pending.md#trazabilidad-de-requisitos) |
| ¿Dónde vive el contexto urbano? | [Servicio, configuración y fuentes](../urban-context-service/README.md), [ADR-020](adr/ADR-020-contexto-urbano-microservicio.md), [DD-005](design-docs/DD-005-contexto-urbano.md) |
