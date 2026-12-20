## Título

ADR-015: Almacenamiento externo y gestión de evidencias fotográficas

## Estado

Aceptado e implementado

## Fecha

2026-11-04; revisión integral: 2026-11-11

## Ámbito

RF05 y aportación de evidencias de RF13; backend, SQL y almacenamiento privado

## Contexto

Una incidencia admite fotografías privadas. SQL y el almacén de objetos pueden fallar por separado.

## Opciones consideradas

Frente a binarios en SQL o acceso directo al bucket se adoptaron objetos privados y mediación del backend. El borrado lógico conserva trazabilidad. La compensación cubre fallos parciales.

## Decisión

Separar metadatos y binarios. Validar y sanear antes de subir. Bloquear cuenta, expediente y reporte y comprobar la capacidad del reporte al confirmar metadatos y auditoría. Compartir autorización con Reportes y volver a comprobar la política tras la subida.

La FK de la foto apunta al Report y permanece estable en una reasociación. En reportes validados, la coordinación vigente o el técnico elegible del trabajo actual puede leer metadatos y contenido. En ese ámbito se ocultan el autor de carga y el nombre original del fichero al consultar el reporte de otra persona.

Cada asignación admite cinco fotografías activas propias. El PUT se ejecuta fuera de SQL. La confirmación vuelve a comprobar la cuenta, el trabajo aceptado y la capacidad bajo bloqueo. Solo un rollback acreditado permite compensar. Ante un resultado incierto se consulta la referencia en otra transacción y se conserva el objeto. [Contrato de trabajo](../design-docs/DD-008-almacenamiento-imagenes.md).

## Consecuencias

El actor de cada foto técnica queda en work_evidence. El [productor](../events/producers.md) conserva en el sobre los identificadores del adjunto, reporte e incidencia vigentes en el instante del hecho. La sexta evidencia activa se rechaza aun en carrera. Un fallo de compensación puede dejar un objeto huérfano. La descarga revalida el acceso tras leer los bytes y antes de responder. Una respuesta ya iniciada puede completarse. [Diseño de evidencias](../design-docs/DD-003-evidencias.md).
