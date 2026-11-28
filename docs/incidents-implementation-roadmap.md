# Incidencias y primera entrega funcional

**DOCUMENTO TEMPORAL. Se eliminará cuando esté lista la primera versión funcional del sistema, tras trasladar la información estable al modelo, los DD y el contrato.**

## Modelo objetivo y fases

1. **Registro y seguimiento.** El informante registra un reporte geolocalizado que abre una incidencia operativa y puede aportar fotografías. El núcleo implementa alta, detalle privado, listados, corrección condicionada e historial. Identidad, catálogos y evidencias proporcionan los permisos, la clasificación y los objetos privados.
2. **Revisión municipal.** Tramitación implementa decisiones justificadas, solicitudes de información, respuestas y prioridad manual. La reasociación conserva la identidad de cada reporte. La derivación asigna el expediente al departamento responsable y habilita su bandeja. Mapas publica una representación autorizada de la provincia. El catálogo urbano ya admite búsqueda independiente.
3. **Trabajo departamental y cierre.** Tras la derivación implementada, quedan por desarrollar la asignación a un equipo o técnico, la aceptación del trabajo, la resolución y el cierre. La implantación depende de la organización, permisos y transiciones descritos en [F01](pending.md#f01).
4. **Contexto y seguimiento transversal.** Fuentes, notificaciones, indicadores y asistencia requieren contratos y datos propios. El alta se mantiene independiente de la disponibilidad de esos proveedores. [Registro funcional](pending.md#funcionalidad).

## Trazabilidad de requisitos

| RF   | Alcance                                                                               | Estado verificado                                                                                            | Seguimiento               |
| ---- | ------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------ | ------------------------- |
| RF01 | Registro/autenticación de usuarios y personal                                         | Implementado por auth/identity; personal mediante invitación a cuenta existente                              | [S01](pending.md#s01)     |
| RF02 | Permisos de ciudadanos, operadores, técnicos, administradores y analistas             | Parcial: roles globales y pertenencias históricas; titularidad y acceso global del núcleo                    | [F02](pending.md#f02)     |
| RF03 | Alta con título, descripción, posición y categoría opcional                           | Implementado: JWT, UUIDv7, Unicode/WGS84, categoría activa opcional y auditoría atómica                      | [Contrato](api/README.md) |
| RF04 | Coordenadas, dirección normalizada y precisión                                        | Parcial: coordenadas y precisión opcional persistidas                                                        | [F03](pending.md#f03)     |
| RF05 | Archivos con validación de tipo y tamaño                                              | Implementado para fotografías JPEG/PNG                                                                       | [Contrato](api/README.md) |
| RF06 | Detalle, estado, fechas e historial propio                                            | Detalle privado e historial paginado de altas, correcciones, revisión, respuestas, prioridad y derivaciones. | [F01](pending.md#f01)     |
| RF07 | Búsqueda de personal por estado, categoría, fecha, prioridad, distrito y departamento | Parcial: estado, categoría, fechas, prioridad y departamento, con paginación SQL estable                     | [F03](pending.md#f03)     |
| RF08 | Incidencias y capas urbanas en un mapa                                                | Parcial: backend provincial implementado                                                                     | [F04](pending.md#f04)     |
| RF09 | Validar, pedir información o rechazar motivadamente                                   | Implementado: revisión y respuesta, categoría activa y prohibición de autorrevisión                          | [Contrato](api/README.md) |
| RF10 | Prioridad manual/asistida con justificación                                           | Manual implementado; asistencia futura                                                                       | [F09](pending.md#f09)     |
| RF11 | Asignar incidencia validada a departamento, equipo o técnico                          | Derivación y transferencia implementadas. Equipo y técnico pendientes.                                       | [F01](pending.md#f01)     |
| RF12 | Transiciones autorizadas y auditadas                                                  | Revisión e información implementadas; ejecución futura                                                       | [F01](pending.md#f01)     |
| RF13 | Comentarios, evidencias y datos de resolución del personal                            | Parcial: evidencias del informante u OPERATOR/ADMIN implementadas                                            | [F01](pending.md#f01)     |
| RF14 | Notificaciones de cambios por canales configurables                                   | Pendiente; preferencias y SMTP de cuenta no cubren incidencias                                               | [F07](pending.md#f07)     |
| RF15 | Indicadores por categoría, territorio, estado y resolución                            | Pendiente                                                                                                    | [F08](pending.md#f08)     |
| RF16 | Duplicados por proximidad, tiempo y semántica                                         | Candidatos por distancia, tiempo, categoría y respaldo. Reasociación manual implementada.                    | [F05](pending.md#f05)     |
| RF17 | Análisis zonal agregado por zona y periodo                                            | Pendiente                                                                                                    | [F08](pending.md#f08)     |
| RF18 | Auditoría administrativa, asistida y de cambios relevantes                            | Auditoría transaccional de invitaciones, reportes, prioridad y evidencias. Consulta administrativa futura.   | [F10](pending.md#f10)     |
| RF19 | Informes operativos/territoriales exportables                                         | Pendiente                                                                                                    | [F08](pending.md#f08)     |
| RF20 | Asistencia para clasificación, prioridad, resumen y recomendaciones con confianza     | Pendiente                                                                                                    | [F09](pending.md#f09)     |
| RF21 | Barrio y distrito a partir de la posición                                             | Pendiente                                                                                                    | [F03](pending.md#f03)     |
| RF22 | Activo urbano próximo asociado                                                        | Búsqueda espacial del catálogo implementada. Asociación con el expediente en diseño.                         | [F06](pending.md#f06)     |
| RF23 | Contexto de fuentes externas                                                          | Pendiente                                                                                                    | [F06](pending.md#f06)     |
| RF24 | Vista de contexto para operador                                                       | Pendiente                                                                                                    | [F06](pending.md#f06)     |
| RF25 | Correlación con variables urbanas históricas                                          | Pendiente                                                                                                    | [F08](pending.md#f08)     |
| RF26 | Fallo externo no impide crear incidencia                                              | Respetado estructuralmente: el alta no llama a externos                                                      | [F06](pending.md#f06)     |
