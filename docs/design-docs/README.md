# Documentos de diseño

Los diseños DD-001 a DD-004 describen la implementación de referencia. Los DD-005 a DD-009 conservan su estado de borrador. Sus notas distinguen la implementación comprobable de la validación del diseño y las ampliaciones pendientes.

Los ADR conservan los motivos de elección. Para proponer un cambio se utiliza la [plantilla del curso](design-docs-template.md), identificando la hipótesis, alternativas y validación. La incorporación de estas descripciones no registra una aprobación nueva.

| Diseño                                                                 | Límite                                                                                                                      |
| ---------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------- |
| [DD-001 Identidad](DD-001-identidad.md)                                | JWT, autorización vigente, correo y canje de invitaciones                                                                   |
| [DD-002 Expediente](DD-002-expediente.md)                              | Reporte y expediente, versiones, reasociación y derivación                                                                  |
| [DD-003 Evidencias](DD-003-evidencias.md)                              | Fotografías del reporte, autorización y compensación SQL/S3                                                                 |
| [DD-004 Territorio](DD-004-territorio.md)                              | Publicación del expediente, precisión por ámbito y consultas espaciales                                                     |
| [DD-005 Contexto urbano](DD-005-contexto-urbano.md)                    | Python y REST, catálogo, CKAN y AEMET. Implementación en revisión                                                      |
| [DD-006 Duplicados y activos](DD-006-duplicados.md)                    | Asociación de incidencias con activos urbanos y trazabilidad                                                                |
| [DD-007 Dashboard municipal](DD-007-dashboard-municipal.md)            | Mapa, indicadores y filtros con autorización técnica vigente en el backend                                                                        |
| [DD-008 Almacenamiento de imágenes](DD-008-almacenamiento-imagenes.md) | Almacenamiento privado y evidencias técnicas por asignación implementados                                                       |
| [DD-009 Auditoría](DD-009-auditoría.md)                                | Integración con Outbox, consulta delegada e historial. [ADR-019](../adr/ADR-019-auditoria-integrada.md) |

[Arquitectura y C4](../architecture.md) · [Decisiones](../adr/README.md) · [Cuestiones abiertas](../pending.md).

El [diseño transversal de observabilidad](../architecture.md#observabilidad-y-calidad) reúne las decisiones de [ADR-021](../adr/ADR-021-observabilidad-local.md) y sus [indicadores](../observability.md). El dashboard municipal de DD-007 tiene alcance funcional propio.
