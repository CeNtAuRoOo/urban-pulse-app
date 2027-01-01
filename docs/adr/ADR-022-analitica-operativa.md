## Título

ADR-022. Selección operativa común y caché de estadísticas municipales

## Estado

Propuesto al equipo e implementado en la rama del panel. La aceptación previa de [DD-007](../design-docs/DD-007-dashboard-municipal.md) corresponde al diseño de partida.

## Fecha

2026-12-31

## Ámbito

Lecturas de incidencias del dominio municipal, mapa y cliente universal. Un proceso backend por entorno local.

## Contexto

Una cuenta puede coordinar un departamento y ejecutar trabajo de otro. Unir páginas en el cliente pierde el orden y el total, multiplica expedientes y deja fuera parte de la cohorte. El mapa ordinario incluye puntos públicos y propios que no pertenecen a la carga de trabajo. Auditoría puede llevar retraso y carece de autoridad para decidir qué trabajo sigue vigente.

## Opciones consideradas

- Ampliar una bandeja existente cambiaría su semántica. Las de revisión, departamento y trabajo conservan sus proyecciones y permisos.
- Calcular siempre en PostgreSQL es una referencia de coste y el modo de reserva. Repetir las agrupaciones municipales sobre la misma selección se puede evitar.
- Cachear por usuario exige reconstruir todas las relaciones y revocaciones en la clave o su invalidación. Los rectángulos y páginas añaden cardinalidad con poca reutilización. Redis o tablas materializadas añadirían coordinación, credenciales u operaciones de reconstrucción sin evidencia que lo justifique.

## Decisión

`IncidentVisibility` comprueba la identidad en cada lectura. `OperationalSelection` comparte el predicado operativo y los límites civiles entre mapa, listado paginado y agregados. Se aplican sobre `incidents` antes de contar o proyectar. El detalle conserva sus propias comprobaciones. La API y las fórmulas se describen en [DD-007](../design-docs/DD-007-dashboard-municipal.md).

Se aplica carga bajo demanda con [Caffeine](https://github.com/ben-manes/caffeine/wiki/Population) (Apache-2.0). El BOM de Spring Boot 4.1.4 resuelve la versión 3.2.4 en el [módulo municipal](../../backend/pom.xml). Solo se reutiliza el DTO inmutable de estadísticas de ámbito **global**, idéntico para ADMIN y OPERATOR vigentes. La clave contiene generación local y seis filtros normalizados, incluidos nulos. La representación, la granularidad diaria y la zona de Madrid son únicas para toda la vida del proceso. Un cambio de versión arranca con la caché vacía. El proceso no conserva tokens, páginas, geometrías, errores ni resultados de acceso restringido por pertenencia. Caffeine coordina una carga por clave, limita entradas y caduca desde la escritura. No se refresca en segundo plano. La respuesta HTTP lleva `Cache-Control: no-store`.

Se captura la generación antes de la primera lectura de la transacción `REPEATABLE_READ`. La primera anotación de Outbox de una transacción publica también un aviso local. Tras confirmar, el oyente incrementa la generación. Una carga iniciada antes puede finalizar para sus lectores originales, pero no repoblar la generación posterior. Un rollback no cambia la generación. La invalidación es deliberadamente conservadora, abarca también hechos sin impacto en el panel y no depende del ACK o de la ingesta. El reemplazo físico se difiere a la política de capacidad y caducidad.

## Consecuencias

En una lectura posterior al retorno de la escritura se usa la nueva generación en ese proceso. Durante el intervalo entre el commit SQL y la notificación puede observarse el cálculo anterior. Cambios por SQL externo, fallos de notificación u otras instancias solo están cubiertos por la caducidad local desde la carga. La autorización se consulta siempre y un fallo no autoriza a servir una entrada anterior. Una caída de PostgreSQL puede impedir incluso un acierto. En entornos con varias réplicas hay que aceptar ese desfase, desactivar la caché o diseñar invalidación compartida.

La capacidad acota también las generaciones anteriores. La presión de escritura reduce el beneficio y el primer cálculo sigue siendo una consulta completa. Véanse [configuración y señales](../observability.md#caché-del-panel-municipal) y [resultados de la comparación](../testing.md#comparación-del-agregado-municipal).
