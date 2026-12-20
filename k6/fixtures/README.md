# Población sintética para k6

El [lanzador](../run.mjs) usa el [seed](../../backend/dev/database/seed.sql) en un proyecto desechable y los [identificadores comunes](../lib/fixtures.js). Distingue el identificador de reporte del de la incidencia a la que está asociado. El sufijo no basta para decidir a qué recurso pertenece un UUID.

| Recurso | Prefijo | Sufijos relevantes |
| --- | --- | --- |
| Cuentas de carga | `029b0000-0000-7000-8000-000000000` | 001 titular, 002 administración, 003 operador, 004 segundo ciudadano, 005 técnico, 006 coordinación, 007 sin verificar y 008 inactiva |
| Categoría | `029b0000-0000-7000-8000-000000000` | 104, activa para el alta |
| Reportes de carga | `029b0000-0000-7000-8000-000000000` | 401 derivado, 403 corregido por su titular, 406 validado |
| Incidencias de carga | `129b0000-0000-7000-8000-000000000` | 401, 403 y 406 para esos reportes |
| Reporte de referencia para ranking | `019a0000-0000-7000-8000-000000000` | 402 |
| Incidencias de referencia para ranking | `119a0000-0000-7000-8000-000000000` | 402 origen y 409 candidata |

Los inicios de sesión de la mezcla emplean `k6.citizen@urbanpulse.test` y `k6.operator@urbanpulse.test`. El smoke de auditoría usa también las cuentas de demostración. La contraseña pública `demo-password` solo corresponde a esta población sintética.

Las respuestas [individual pública](maps-incident.json), [del titular](maps-owner.json), [agrupada](maps-cluster.json) y de [reporte derivado](report-routed.json) fijan estructuras para las pruebas offline. El titular de un reporte validado puede ver coordenadas exactas sin acceso al detalle privado. La asignación departamental del reporte incluye `id`, `name` y `code`. Antes de medir se compara la respuesta del operador con el último ejemplo, normalizando únicamente los tres instantes variables tras validar su formato.
