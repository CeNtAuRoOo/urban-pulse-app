# Diagramas de UrbanPulse

Cada vista tiene una fuente Mermaid `.mmd` independiente. Los enlaces abren el texto editable. Para ver el gráfico utiliza un visor Mermaid o [genera los SVG en local](#generación-local). La carpeta `images/` queda fuera de Git.

## C4 — contexto, contenedores y componentes

| Vista | Qué permite identificar |
| --- | --- |
| [L1 · Contexto](c4-context.mmd) | Los seis roles, sus responsabilidades, correo, fotografías y proveedores de contexto. |
| [L2 · Contenedores](c4-containers.mmd) | Los tres orígenes REST, la delegación de identidad, las bases independientes y la entrega mediante Outbox y RabbitMQ, con recogida opcional por proceso. |
| [C4 nivel 3 · Backend municipal](c4-backend.mmd) | Módulos de negocio, persistencia, Outbox y servicios externos. |
| [C4 nivel 3 · Audit Service](c4-auditoria.mmd) | Separación entre ingesta y autorización de lecturas. |

Las vistas utilizan diagramas de flujo Mermaid con el alcance de cada nivel C4. Las flechas muestran quién inicia una llamada o en qué sentido circula un mensaje. En L2 ambos clientes AMQP inician la conexión con RabbitMQ. El dominio publica y auditoría consume. El publicador forma parte del backend municipal. En desarrollo Mailpit captura el correo. El laboratorio de imágenes utiliza datos sintéticos y tiene S3 inactivo. El ensayo independiente sustituye el dominio por un doble HTTP y un emisor sintético.

## Modelo relacional

| Vista | Contenido y límites |
| --- | --- |
| [ER01 · Incidencias y reportes](relacional-01-incidencias.mmd) | La categoría y la prioridad pertenecen al expediente. El reporte conserva su titular, su versión, sus fotos y su historia cuando cambia de incidencia. |
| [ER02 · Tramitación y trabajo](relacional-02-tramitacion.mmd) | Revisiones, prioridad, derivaciones, comentarios, asignaciones y evidencias. Las notificaciones siguen en diseño. |
| [ER03 · Identidad y organización](relacional-03-organizacion.mmd) | Roles globales, verificación, invitaciones, episodios departamentales, equipos y adscripciones. El emisor, el titular del canje y el revocador tienen referencias independientes. |
| [ER04 · Contexto urbano](relacional-04-contexto.mmd) | Catálogo PostGIS con barrios y distritos, ejecuciones, estaciones y observaciones. El bloque de asociación al expediente sigue en diseño. |
| [ER05 · Respuestas del informante](relacional-05-respuestas.mmd) | Una respuesta por solicitud. La clave compuesta garantiza que la revisión pidió información sobre el mismo reporte. |
| [ER06 · Auditoría](relacional-06-auditoria.mmd) | Outbox municipal, contrato AMQP y registro de solo adición. El UUID identifica el hecho y `requestId` agrupa hechos de una petición. Las referencias entre bases son lógicas. |

Las vistas comparten entidades. Una tabla citada solo por su nombre o su clave se desarrolla en otra vista. Las claves y los tipos exactos se definen en las migraciones de [dominio](../../backend/src/main/resources/db/migration/), [auditoría](../../audit-service/src/main/resources/db/migration/) y [contexto](../../urban-context-service/migrations/versions/). En ER06, `AuditMessage` representa un mensaje y sus posibles reentregas.

## Clases y secuencias

- [Catálogo de clases simplificado](clases-simplificado.mmd). Agrupa entidades, valores embebidos, enumeraciones y proyecciones. Las flechas ilustran referencias de tipo y dependencias seleccionadas. Consulta claves y cardinalidades en las vistas ER. Los grupos con prefijo `Futuro` contienen conceptos de diseño.
- [Autorización de contexto](contexto-acceso.mmd). Comprobación por petición, sin transferir la clave JWT.
- [Ingesta municipal](contexto-ingesta.mmd). Exclusión, validación, publicación y conservación ante fallos.
- [Consulta meteorológica](contexto-aemet.mmd). Sincronización por estación, caducidad y recuperación.
- [Escritura, publicación e ingesta](auditoria-entrega.mmd). Distingue la confirmación del broker de la persistencia en destino.
- [Consulta protegida](auditoria-consulta.mmd). Explica la revalidación del contexto y la respuesta cuando cambia el acceso. Consulta las [reglas de publicación y acceso](../architecture.md#entrega-de-eventos) y el [contrato interno](../api/internal/openapi.yaml).

## Procesos y estados

| Vista | Qué permite identificar |
| --- | --- |
| [Outbox · Reserva y reintentos](auditoria-outbox.mmd) | Reservas, confirmaciones, reintentos y vencimiento. |
| [RabbitMQ · Enrutamiento y cuarentena](auditoria-rabbitmq.mmd) | Colas por versión, enrutamiento y DLQ. |
| [Panel municipal](sistema-panel.mmd) | Revalidación por lectura, cálculo de estadísticas, omisión de la caché e invalidación tras el commit. |
| [Observabilidad local](sistema-observabilidad.mmd) | Recogida opcional en el entorno integrado y en el laboratorio de carga. Las redes, claves y series son independientes. [Indicadores y consultas](../observability.md). |
| [Sondas de salud · Dependencias por operación](sistema-disponibilidad.mmd) | Dependencias que comprueba cada sonda. |
| [Reporte ciudadano · Revisión y respuesta](sistema-reportes.mmd) | Validación, información adicional y rechazo. |
| [Incidencia municipal · Asignación y cierre](sistema-incidencias.mmd) | Derivación, trabajo, resolución y reapertura. |
| [Duplicados · Selección y reasociación](sistema-duplicados.mmd) | Candidatos espaciales, concurrencia y destino del origen. |
| [Evidencias · Almacenamiento y consistencia](sistema-evidencias.mmd) | Carga privada, confirmación y compensación. |

Los ciclos del [reporte y la incidencia](../design-docs/DD-002-expediente.md) se leen por separado. La guía de [operación](../operations.md) explica cómo comprobar la entrega de eventos y diagnosticar las dependencias.

## Generación local

Con PowerShell 7 y Mermaid CLI (`mmdc`) en el PATH, ejecuta desde la raíz del repositorio:

```powershell
./scripts/diagrams.ps1
```

El [generador](../../scripts/diagrams.ps1) admite `-Group c4`, `relational`, `classes`, `audit`, `context` o `system`. Por defecto recorre todas las fuentes y escribe un SVG por archivo, por ejemplo `c4-context.mmd` en `images/c4-context.svg`. Crea la carpeta si falta y se detiene si el renderizador falla. Conserva los demás archivos de la carpeta. Si renombras una fuente, puedes retirar la vista local con el nombre antiguo.

## Criterios de sincronización

1. Contrasta el [modelo de dominio](../domain-model.md), los [contratos](../api/README.md), las migraciones y las [decisiones de arquitectura](../adr/README.md). Distingue comportamiento vigente, histórico y propuesto.
2. Actualiza las vistas afectadas y el inventario. Conserva el tema neutro y enlaza las fuentes `.mmd` desde la documentación. Las imágenes locales son regenerables.
3. Al revisar los SVG comprueba etiquetas, conectores, cardinalidades y recortes. En ER03, el creador de equipo figura en el [evento de alta](../events/producers.md). La tabla `teams` solo referencia al departamento.
4. Si cambia un límite del sistema, revisa las vistas C4 y las secuencias. Véanse [ADR-019](../adr/ADR-019-auditoria-integrada.md) y [O04](../pending.md#o04).
