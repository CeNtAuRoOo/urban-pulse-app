# DD-007 — Dashboard de gestión municipal de incidencias

| Campo | Valor |
| --- | --- |
| Estado | Aceptado por el equipo. Panel operativo implementado |
| Autoría original | Grupo 18 — Mario Polaino Blanco |
| Fecha / revisión | 2026-11-30 / 2026-12-31 |
| Iteración | Iteración 2 y cierre técnico de entrega |
| Revisión | Aceptación comunicada por el equipo. Sin atribuir una revisión individual ni aprobación docente |

## 1. Resumen ejecutivo

El [panel municipal](../../frontend/src/features/dashboard/) reúne la carga de trabajo, su distribución y evolución, un mapa y una lista paginada. La unidad de análisis es la incidencia operativa. Varios reportes sobre el mismo problema aportan un solo expediente. [ADR-022](../adr/ADR-022-analitica-operativa.md) fija la selección común y la caché.

## 2. Contexto y problema

El diseño de noviembre partía de una pantalla de avisos y de una operación futura. Después de separar `Report` e `Incident`, las bandejas resolvían revisión y trabajo por separado. Sus páginas no permiten deducir totales de una cuenta con varios ámbitos. La demora del registro de [auditoría](DD-009-auditoría.md) tampoco permite reconstruir el estado actual.

## 3. Objetivos y alcance

El [inicio](../../frontend/src/app/index.tsx) abre `/dashboard` con permisos operativos, `/audit` para auditoría sin trabajo operativo y `/reports` para el resto. Se conservan las bandejas, perfil, gestor de catálogos y visor ciudadano. El panel facilita entrar en el detalle y tramitar según los controles actuales. Quedan fuera exportación, hotspots, actualización automática, predicción, vínculos a activos, meteorología y filtros por barrio o distrito. Falta una correspondencia territorial fiable en el dominio ([DD-005](DD-005-contexto-urbano.md) y [DD-006](DD-006-duplicados.md)).

## 4. Requisitos y criterios de aceptación

| Requisito | Criterio observable |
| --- | --- |
| RF02 | Un cambio de rol, equipo o asignación modifica la siguiente consulta. Ninguna fila, grupo ni total ajeno |
| RF07 | Mismos filtros de estado, categoría, prioridad, unidad y alta. Orden estable y página acotada. Distrito pendiente |
| RF08 | El mapa añade viewport y contorno provincial. La lista sigue disponible sin callejero |
| RF15 | Totales, desgloses, serie de altas y primera resolución reproducibles. Territorio pendiente |
| RF17 | Análisis zonal pendiente. El zoom no calcula estadísticas de zona |
| Calidad | La misma respuesta funcional con la caché activa o desactivada. Tiempos, consultas y errores medibles |

## 5. Arquitectura y dependencias

El cliente universal usa Expo Router, TanStack Query y GeoMap con Leaflet. Cada selección se aplica al confirmar el formulario. La clave remota separa sesión, servicio, ruta, filtros y, según el caso, página o rectángulo. Las consultas obsoletas admiten cancelación. Los desplazamientos del mapa se estabilizan antes de consultar. La salida de sesión limpia los datos privados. Las cifras y fechas están disponibles como texto, también en móvil.

El dominio revalida cuenta activa, versión, ciudadanía y correo verificado. [ADR-009](../adr/ADR-009-rbac-departamentos-equipos.md) y [ADR-010](../adr/ADR-010-ciclo-vida-y-asignaciones.md) determinan quién puede actuar. El estado de la incidencia reside en PostgreSQL del dominio. Ninguna lectura depende de consultar las bases de auditoría o contexto.

## 6. Alternativas consideradas

Una consulta que devolviera a la vez mapa, lista y agregados obligaría a repetirlos al desplazar el mapa o pasar de página. Descargar todas las páginas elevaría el coste y mezclaría instantáneas. Se conservan lecturas independientes y un predicado común. El cliente dibuja las barras con componentes universales y reutiliza el detalle y el visor. No hace falta un motor gráfico adicional.

## 7. Diseño e interfaces

Los [contratos públicos](../api/README.md) definen tres lecturas bajo `/api/v1`.

| GET | Resultado |
| --- | --- |
| `/analytics/statistics` | `StatisticsDTO` agregado, con `calculatedAt` del cálculo, conservado en los aciertos |
| `/analytics/incidents` | Página de `IncidentDTO`. Página inicial 1, tamaño 20 por defecto, de 1 a 100. El cliente pide 10. Alta e ID descendentes, opcionalmente precedidos por `priority,asc` o `priority,desc` con nulos al final |
| `/map/incidents?scope=operational` | Añade `minLat`, `minLon`, `maxLat`, `maxLon` y `zoom` obligatorios. Se mantienen contorno, agrupación, límite de 1.000 resultados y tiempo de 5 s de [ADR-017](../adr/ADR-017-mapas-provinciales-privacidad.md) |

`OPERATOR` y `ADMIN` tienen ámbito global. Para el resto se toma la unión sin duplicados de departamentos activos coordinados y trabajo técnico vigente, individual o colectivo, con episodio y pertenencia elegibles. La mera adscripción técnica permite ver el panel vacío. Un ciudadano o `AUDITOR` sin capacidad adicional recibe 403. La visibilidad por publicación o por un reporte propio queda limitada al visor ordinario. La apertura de un punto exige `canAccessPrivateDetail` y el servidor vuelve a autorizar el detalle.

Se excluyen absorbidas antes de agrupar. Los filtros opcionales `status`, `categoryId`, `priority` y `departmentId` se combinan con AND y comparan los valores actuales. La ausencia de filtro admite también valores sin asignar. `from` y `to` delimitan el alta de la incidencia, ambos incluidos, de 1 a 90 fechas civiles de `Europe/Madrid`. El intervalo SQL va del inicio local del primer día al inicio excluido del siguiente al último, incluso con días de 23 o 25 horas. Sin ambos límites se toma todo el histórico autorizado. Por ejemplo, `GET /api/v1/analytics/statistics?priority=HIGH&from=2026-03-29&to=2026-03-29` abarca desde las 23:00 UTC del 28 hasta las 22:00 UTC del 29, extremo final excluido.

### Indicadores

| Dato | Definición dentro de la selección |
| --- | --- |
| Total y estados | Una fila por incidencia. Pendientes en `PENDING`, en curso en `IN_PROGRESS`, terminadas en `RESOLVED` o `CLOSED`. Activas son las restantes. Pendientes y en curso están incluidas en activas |
| Atención prioritaria | Activas `HIGH` o `CRITICAL`. Una prioridad ausente queda fuera de este contador |
| Distribuciones | Recuentos por estado, categoría, prioridad y departamento. Hasta 12 claves con valor por dimensión, ordenadas por frecuencia y clave. `other=true` agrupa el resto. `key=null` con `other=false` identifica ausencias reales |
| Altas diarias | Un punto por fecha del periodo, con cero para días sin altas. Sin periodo, 30 días hasta la última alta filtrada, o serie vacía si no hay ninguna. No reconstruye estados anteriores |
| Resolución | Para cada incidencia, mínimo `changed_at` de `incident_status_changes` hacia `RESOLVED` desde el alta. Media de los segundos transcurridos divididos por 3.600, redondeada a tres decimales. `resolutionSample` cuenta expedientes con transición válida. Sin muestra, `meanResolutionHours=null`. Una reapertura limpia `resolved_at` y conserva aquella primera transición |

Las distribuciones y el tiempo se calculan sobre la cohorte completa, aunque la serie por defecto sea más corta. Los tres recursos se actualizan por interacción y pueden diferir durante una escritura. Solo el mapa cambia al hacer zoom. El botón de actualización vuelve a consultar y puede recuperar un cálculo todavía vigente.

### Errores y privacidad

Los parámetros desconocidos, repetidos o inválidos producen 400. Credenciales inválidas o caducadas producen 401. Una pérdida de ámbito oculta el contenido privado. El mapa puede devolver 422 por exceso de resultados y 429 con `Retry-After`. Los errores transitorios permiten reintentar la sección afectada. Un fallo de indicador se distingue de un total cero. El contorno local y las cifras siguen siendo útiles sin las teselas opcionales.

## 8. Decisiones y costes

La caché de [ADR-022](../adr/ADR-022-analitica-operativa.md) aprovecha la repetición municipal. El trabajo autorizado por relaciones se calcula en cada petición. La lista y el mapa consultan el dominio de nuevo. La invalidación local evita integrar el broker en la ruta de lectura, a cambio de una ventana de desfase acotada por la caducidad para escrituras externas.

## 9. Implementación y migración

Se han publicado los agregados y la página operativa junto a la ampliación aditiva del mapa. Las bandejas mantienen sus contratos. Se reutilizan las tablas, historial de transiciones y proyección de técnicos vigentes. No hay migración, carga de históricos ni índice nuevo. Se puede desactivar la caché sin cambiar el cliente.

## 10. Verificación y evaluación

`ProcessingPostgresIT` contrasta las tres representaciones, la reasociación, la autorización tras cambios, las fechas civiles y la reapertura. `StatisticsCacheTest` comprueba caducidad, capacidad y carreras. Las pruebas web distinguen laboratorios reales y fallos simulados. Véanse [resultados](../testing.md#panel-municipal-y-caché-del-31122026) y [ensayo k6](../../k6/README.md#caché-del-panel-municipal).

## 11. Riesgos y cuestiones abiertas

Cambios frecuentes reducen los aciertos. La latencia en frío y el tiempo de respuesta con varias instancias requieren medición en destino. Las posibles discrepancias por contorno se explican en [DD-004](DD-004-territorio.md). La validación en dispositivos y el trabajo territorial quedan en [pendientes](../pending.md).

## 12. Revisión y resultado

El equipo ha aceptado la orientación del diseño. Esta revisión sustituye el ejemplo preliminar de estadísticas por el contrato implementado. Mantiene separadas la aceptación del diseño, las pruebas locales y la validación externa.
