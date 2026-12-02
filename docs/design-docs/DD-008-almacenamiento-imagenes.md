# DD-008 — Revisión del almacenamiento externo y ampliación de evidencias técnicas

| Metadato                | Valor                                                                                                                                                                                                                                                                                                                                                                                                                                |
| ----------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| Estado                  | Borrador                                                                                                                                                                                                                                                                                                                                                                                                                             |
| Autoría                 | Grupo 18 — Mario Polaino Blanco                                                                                                                                                                                                                                                                                                                                                                                                      |
| Fecha / última revisión | 2026-11-30                                                                                                                                                                                                                                                                                                                                                                                                                           |
| Iteración               | Iteración 2 — Evolución funcional y arquitectónica de UrbanPulse — fase de diseño                                                                                                                                                                                                                                                                                                                                                    |
| Revisores               | Miembros de UrbanPulse y el profesor                                                                                                                                                                                                                                                                                                                                                                                                 |
| Enlaces                 | [DD-006](DD-006-duplicados.md), [DD-009](DD-009-auditoría.md), [DD-003](DD-003-evidencias.md), [ADR-004](../adr/ADR-004-neon-object-storage.md), [ADR-015](../adr/ADR-015-almacenamiento-evidencias.md), [ADR-009](../adr/ADR-009-rbac-departamentos-equipos.md), [ADR-010](../adr/ADR-010-ciclo-vida-y-asignaciones.md), [C4](../diagrams/README.md), [OpenAPI](../api/openapi/paths/evidencias.yaml), [Pendientes](../pending.md). |

## 1. Resumen ejecutivo

UrbanPulse ya almacena las fotografías de los reportes en Neon Object Storage, según ADR-004, ADR-015 y DD-003. Proponemos mantener este proveedor y ampliar el sistema para permitir que los técnicos adjunten fotografías del trabajo realizado. Las nuevas evidencias estarán vinculadas a la ejecución del expediente, sin confundirse con los adjuntos del ciudadano. Reutilizaremos el bucket privado, el SDK compatible con S3 y las garantías actuales de validación y consistencia. El principal riesgo es ampliar los permisos de los técnicos sin exponer reportes o fotografías ajenos a su trabajo.

## 2. Contexto y problema

El [ADR-004](../adr/ADR-004-neon-object-storage.md) seleccionó Neon Object Storage el 11 de octubre de 2026 frente a Cloudinary y otros proveedores. El [ADR-015](../adr/ADR-015-almacenamiento-evidencias.md) y el [DD-003](DD-003-evidencias.md) recogen su implementación: bucket privado, FK obligatoria al reporte, saneamiento de imágenes, límites, autorización, compensación entre PostgreSQL y el almacén, y borrado lógico. [`ObjectStorageService`](../../backend/src/main/java/es/grupo18/urbanpulse/attachment/service/ObjectStorageService.java) utiliza `S3Client` para subir, descargar y compensar objetos.

Las fotografías del trabajo municipal no son necesariamente evidencias del reporte ciudadano. La escritura sobre los adjuntos del reporte se congela fuera de `REPORTED` y `AWAITING_INFORMATION`; el rol `TECHNICIAN` por sí solo no concede acceso a expedientes ni a fotos de terceros. Reutilizar la ruta actual ampliando sus permisos mezclaría la procedencia de las evidencias y rompería estas reglas.

El enunciado pide almacenamiento externo y cita Cloudinary como ejemplo. Como Neon ya cubre ese requisito, no planteamos cambiar de proveedor. Mantendremos los límites actuales y el borrado lógico, y diseñaremos la ampliación para las fotografías de los trabajos técnicos. DD-003 seguirá siendo la referencia del flujo ciudadano. El registro de cambios se integrará con el microservicio de [DD-009](DD-009-auditoría.md).

## 3. Objetivos, no objetivos y alcance

**Objetivos**

- O1. Justificar la continuidad de Neon Object Storage y enlazar las decisiones previamente registradas.
- O2. Preservar el contrato, las restricciones y la trazabilidad de las evidencias ciudadanas existentes.
- O3. Diseñar la ampliación para fotografías de ejecución técnica vinculadas a trabajos autorizados, sin hacer pasar esas evidencias por reportes ciudadanos.
- O4. Reutilizar saneamiento, almacenamiento privado, autorización, compensación y auditoría; aplicar las restricciones de formato, tamaño y borrado lógico también al nuevo flujo.

**No objetivos**

- N1. Sustituir Neon por Cloudinary, crear un nuevo microservicio de archivos o almacenar imágenes binarias en PostgreSQL.
- N2. Añadir formatos de vídeo/documentos, modificar los límites de los reportes o implementar URLs públicas.
- N3. Definir aquí todo el ciclo de asignación, aceptación, resolución o la arquitectura del futuro servicio de auditoría.
- N4. Migrar objetos a otro proveedor o implementar el purgado físico.

**Dentro del alcance:** integración de almacenamiento vigente; diseño de evidencias de ejecución, sus referencias, permisos, contratos candidatos y pruebas.

**Fuera del alcance:** migración de objetos existentes, cambios de proveedor, retención física y reconciliación productiva (S03), diseño completo de F01 y otros microservicios.

## 4. Requisitos y drivers arquitectónicos

Los RF proceden del enunciado; los RQ, RC y prioridades son propuestas. Se mantendrán los límites de DD-003 para reportes y se propone aplicarlos también a las evidencias técnicas.

| ID    | Tipo        | Necesidad / escenario                        | Criterio de aceptación y evidencia                                                                                                         | Prioridad |
| ----- | ----------- | -------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------ | --------- |
| RF05  | Funcional   | Fotografías válidas y almacenamiento externo | Pruebas de JPEG/PNG, tamaño y dimensiones; metadatos SQL sin binario; objeto privado                                                       | Alta      |
| RF06  | Funcional   | Consultar evidencias autorizadas             | Titular y personal con permiso obtienen solo recursos de su ámbito                                                                         | Alta      |
| RF13  | Funcional   | Aportar evidencia del trabajo técnico        | Técnico autorizado sube foto vinculada a trabajo propio o de equipo; se registra autor y procedencia                                       | Alta      |
| RF02  | Funcional   | Acceso por rol y asignación                  | Técnico sin asignación, con pertenencia revocada o de otro equipo no obtiene ni modifica evidencia ajena; pruebas de concurrencia          | Alta      |
| RF26  | Funcional   | Indisponibilidad del almacén                 | Fallo de subida no elimina ni impide crear reporte previamente registrado; error explícito y reintento autorizado                          | Alta      |
| RQ-E1 | Calidad     | Subidas concurrentes                         | Máximo vigente de 5 activas por reporte; se propone el mismo máximo por trabajo técnico; test concurrente, sin éxito por encima del límite | Alta      |
| RQ-E2 | Calidad     | PUT correcto y confirmación SQL fallida      | No queda evidencia activa; se intenta compensación y se registra su fallo si no prospera                                                   | Alta      |
| RQ-E3 | Calidad     | Carga de imágenes cercanas al límite         | Medir p95/p99, memoria y errores en pruebas de carga; umbral/SLO pendiente tras línea base                                                 | Media     |
| RC-E1 | Restricción | Privacidad y compatibilidad                  | Bucket privado, backend autenticado, sin bytes en SQL ni claves públicas; regresión de ADR-004/015                                         | Alta      |

## 5. Arquitectura actual y dependencias

- **C4 Contexto/Contenedores:** [contexto](../diagrams/images/c4-context.svg), [contenedores](../diagrams/images/c4-containers.svg), [draw.io](../diagrams/c4.drawio).
- **Flujo actual:** el cliente Expo crea el reporte mediante REST y después adjunta la imagen. Spring Boot valida acceso, sanea, ejecuta PUT en el bucket compatible S3 y confirma metadatos y auditoría en PostgreSQL. La descarga pasa por el backend autenticado. DD-003 es la referencia detallada del flujo.
- **Dependencias:** `attachment`, `shared.storage`, `reports`, `incidents`, `AuditEvent`, JWT, SDK AWS S3, Flyway y PostgreSQL. F01 ([pendientes](../pending.md)) define el futuro trabajo técnico y autorización de asignaciones; S03 conserva pendientes de retención/huérfanos. El uso del SDK AWS no implica que el proveedor sea Amazon S3.

## 6. Alternativas consideradas

| Alternativa | Descripción                                                                              | Ventajas                                                             | Inconvenientes / riesgos                                                                                         | Evidencia disponible                                                |
| ----------- | ---------------------------------------------------------------------------------------- | -------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------- |
| A           | Mantener Neon Object Storage y reutilizar el servicio para evidencias técnicas           | Reutiliza bucket, SDK, saneamiento y pruebas; no migra archivos      | Dependencia del proveedor y necesidad de diseñar permisos técnicos y consistencia SQL/S3                         | ADR-004/015, DD-003, código S3                                      |
| B           | Migrar a Cloudinary                                                                      | Funciones especializadas de transformación y distribución multimedia | Nuevas integraciones, migración y garantías por revalidar; funciones no requeridas para las fotografías actuales | Alternativa ya contemplada en ADR-004; sin benchmark comparativo    |
| C           | Otro almacenamiento compatible S3 (p. ej. Amazon S3 o R2)                                | Puede conservar el modelo de objetos y parte del SDK                 | Cambios de configuración, cuotas, compatibilidad y costes por comprobar                                          | Compatibilidad del diseño actual, no verificación de otro proveedor |
| D           | Mantener Neon, pero permitir a los técnicos escribir directamente en reportes ciudadanos | Menos cambios iniciales en rutas                                     | Confunde procedencia, obliga a romper congelación de reportes y puede exponer datos de terceros                  | Política de DD-003 y ADR-015                                        |

**Criterios de comparación:** privacidad, separación de responsabilidades, trazabilidad, compatibilidad, esfuerzo de migración, coste de operación y disponibilidad.

Elegimos A. No hay ningún requisito nuevo de transformación de imágenes que justifique cambiar Neon. Vincularemos las evidencias técnicas al trabajo, separadas de `Attachment`, y reutilizaremos el saneamiento y almacenamiento existentes. Así se conservan los contratos del reporte y se evita una migración de objetos. La comparación se basa en los requisitos y el código, no en mediciones comparativas de costes o rendimiento.

## 7. Diseño propuesto

### 7.1. Visión y diagramas C4

- **L1:** sin cambio de proveedor ni de actores respecto al C4 existente; el técnico utiliza el servicio mediante UrbanPulse.
- **L2:** mismos contenedores: frontend Expo, backend Spring Boot, PostgreSQL y bucket privado Neon. No se añade infraestructura. El C4 existente sirve de referencia. Los cambios de auditoría se recogen en DD-009.
- **L3:** mantener `AttachmentController`, `AttachmentService`, `ImageSanitizer`, `AttachmentRepository`, `ObjectStorageService` para reportes. Proponer un componente de evidencias de trabajo que reutilice `ImageSanitizer` y `ObjectStorageService`; su ubicación exacta se acordará con el módulo F01. No ampliar indiscriminadamente `ReportAccess`.

```mermaid
sequenceDiagram
  actor T as Técnico autorizado
  participant F as Cliente Expo
  participant B as Backend: evidencias de trabajo
  participant D as PostgreSQL
  participant S as Neon Object Storage
  T->>F: Adjuntar evidencia a trabajo asignado
  F->>B: POST de evidencia (contrato candidato)
  B->>D: Validar asignación activa y permisos
  B->>B: Validar y sanear fotografía
  B->>S: PUT clave opaca
  alt Fallo del almacén
    S-->>B: Error
    B-->>F: 503, trabajo permanece
  else Objeto almacenado
    S-->>B: OK
    B->>D: Bloquear y revalidar ámbito, estado y límite, y persistir autor y evento pendiente de auditoría
    alt Confirmación SQL correcta
      D-->>B: Commit
      B-->>F: 201
    else Fallo o cambio de asignación
      D-->>B: Rollback
      B->>S: DELETE compensatorio
      B-->>F: Error correspondiente
    end
  end
```

El flujo de reportes ciudadanos se mantiene como en DD-003. Una vez incorporada la arquitectura de DD-009, la transacción de metadatos de ambos flujos guardará el evento en la Outbox; la publicación y el almacenamiento definitivo serán asíncronos.

### 7.2. Interfaces y contratos

El prefijo sigue siendo `/api/v1`. [Contrato actual de evidencias](../api/openapi/paths/evidencias.yaml):

| Operación vigente                                            | Finalidad                                                  |
| ------------------------------------------------------------ | ---------------------------------------------------------- |
| `POST /reports`                                              | Registrar reporte y expediente, independiente de la subida |
| `POST /reports/{reportId}/attachments`                       | Subir multipart; 201 y Location                            |
| `GET /reports/{reportId}/attachments`                        | Listar evidencias activas, hasta 5                         |
| `GET /reports/{reportId}/attachments/{attachmentId}`         | Metadatos autorizados                                      |
| `GET /reports/{reportId}/attachments/{attachmentId}/content` | Descargar contenido privado                                |
| `DELETE /reports/{reportId}/attachments/{attachmentId}`      | Baja lógica, 204; repetición 404                           |

**Ampliación propuesta, pendiente de contrato F01:** usar una colección de evidencias subordinada al trabajo/asignación. Los nombres siguientes ilustran el contrato, no son rutas existentes ni definitivas; el recurso padre deberá coincidir con el identificador de trabajo acordado en F01.

| Operación candidata                                                       | Resultado                                                |
| ------------------------------------------------------------------------- | -------------------------------------------------------- |
| `POST /work-assignments/{assignmentId}/attachments`                       | Multipart, 201 + Location                                |
| `GET /work-assignments/{assignmentId}/attachments`                        | Metadatos activos, 200                                   |
| `GET /work-assignments/{assignmentId}/attachments/{attachmentId}`         | Metadatos de una evidencia, 200                          |
| `GET /work-assignments/{assignmentId}/attachments/{attachmentId}/content` | Bytes privados, 200                                      |
| `DELETE /work-assignments/{assignmentId}/attachments/{attachmentId}`      | Baja lógica, 204 cuando el estado y permisos lo permitan |

Ejemplo del DTO propuesto para una evidencia técnica:

```json
{
  "id": "019a6fb0-1234-7000-8000-000000000002",
  "assignmentId": "019a6fb0-1234-7000-8000-000000000001",
  "uploadedBy": "019a6fb0-1234-7000-8000-000000000003",
  "fileName": "reparacion.jpg",
  "contentType": "image/jpeg",
  "sizeBytes": 245870,
  "createdAt": "2026-11-30T10:00:00Z"
}
```

No se devuelven claves de almacenamiento ni URLs públicas. Los campos definitivos y su visibilidad se acordarán al concretar el contrato F01. Las respuestas privadas tendrán `Cache-Control: no-store`. Se conservarán el formato de errores y los códigos del proyecto: 400 para petición inválida, 401/403 para autenticación y autorización, 404 para recurso inexistente o fuera del ámbito, 409 para estado congelado o límite, 413 para tamaño, 422 para formato o descripción y 503 para fallo externo. POST no es idempotente por defecto. Si se pierde la respuesta de una subida, se consultará la colección antes de reintentar para evitar crear otra evidencia por error. Al implementar el nuevo flujo se actualizarán el fragmento OpenAPI correspondiente y la versión consolidada del contrato.

### 7.3. Modelo y gestión de datos

Se conserva `Attachment.report_id` obligatorio, autor, `storage_key` única, metadatos y `deletedAt`, según [DD-003](DD-003-evidencias.md). La reasociación del reporte mantiene sus fotografías y la procedencia sin mover objetos, tal como se describe en [DD-002](DD-002-expediente.md) y [DD-006](DD-006-duplicados.md).

Se propone una entidad lógica separada `WorkEvidence` vinculada obligatoriamente al trabajo/asignación y al autor real, con los mismos metadatos básicos y baja lógica. La incidencia se obtiene a través de la asignación. La elección de tabla y nombre definitivos se coordinará con F01; no se crean reportes ciudadanos ficticios, no se hace nullable la FK actual y no se cambia `Attachment` para duplicar `incidentId`.

```mermaid
erDiagram
  INCIDENT ||--o{ REPORT : agrupa
  REPORT ||--o{ ATTACHMENT : evidencia_ciudadana
  USER ||--o{ ATTACHMENT : aporta
  INCIDENT ||--o{ WORK_ASSIGNMENT : trabajo_propuesto
  WORK_ASSIGNMENT ||--o{ WORK_EVIDENCE : evidencia_propuesta
  USER ||--o{ WORK_EVIDENCE : autor_real
```

`WORK_ASSIGNMENT` y `WORK_EVIDENCE` son conceptos propuestos, no tablas verificadas en la implementación. Las referencias históricas deben sobrevivir a reasignaciones y cambios de equipo. Una clave opaca única no colisionará entre reportes y trabajos. Se mantienen los cinco adjuntos activos por reporte; se propone un límite separado de cinco fotos activas por trabajo, no cinco por incidencia normalizada. Su aplicación exacta dependerá de qué representa el recurso trabajo en F01. La baja lógica conserva fila y objeto. No se elimina físicamente el binario en esta ampliación. La retención definitiva, el purgado y la reconciliación de huérfanos siguen pendientes S03. No hay migración de objetos entre proveedores al conservar Neon; puede requerirse una migración Flyway aditiva de metadatos para las nuevas evidencias, sin reescribir V1 aplicada.

### 7.4. Fallos, concurrencia y resiliencia

Se conservarán las garantías de DD-003: subida fuera de la transacción SQL, revalidación bajo bloqueo antes del commit, límite concurrente y compensación si falla la confirmación. En los trabajos se bloquearán la cuenta, el expediente y la asignación en el orden que defina F01. Justo antes de confirmar se comprobarán la pertenencia activa, el permiso de escritura, el estado del trabajo y el número de evidencias. Los bloqueos deberán coordinarse con la reasignación y finalización del trabajo; se probarán las carreras entre estas operaciones. No se mantendrán transacciones abiertas durante la transferencia de archivos. Registrar el evento de auditoría en la transacción de metadatos: con DD-009 se insertará en la Outbox dentro de la misma transacción, sin esperar al broker ni al servicio receptor.

Si falla el PUT, se informará del error sin perder el trabajo ni el reporte. Si falla el commit, se intentará eliminar únicamente el objeto recién creado; si falla esa compensación, se registrará el error para su futura reconciliación. No existe una transacción atómica entre PostgreSQL y el almacén. Mantendremos los límites actuales del SDK (60 s por llamada y 30 s por intento, documentados en DD-003), que no constituyen un SLO HTTP. El reintento manual requerirá que el trabajo siga autorizado. El borrado lógico ordinario no elimina el objeto del proveedor.

### 7.5. Seguridad

Las fotografías actuales conservan sus permisos y congelación: titular y personal global según estado; coordinador vigente lee reportes `VALIDATED` de su departamento con redacción donde procede; técnico sin otro permiso no adquiere acceso a fotografías de ciudadanos por pertenecer a un departamento. Un marcador público nunca concede acceso.

Para evidencias técnicas, propuesta de mínimo privilegio: `TECHNICIAN` solo lee y añade fotografías de trabajos con asignación activa a sí mismo o a un equipo al que pertenece de forma vigente. Operador/administrador y coordinador acceden según ámbito operativo y reglas F01. La baja lógica de una evidencia durante la ejecución se propone limitada a su autor autorizado y al personal con competencia expresa; bloquear escritura al finalizar el trabajo, sin habilitar acceso histórico indiscriminado al técnico anterior. La política exacta de estados, lectura histórica y baja se revisará con F01 antes de implementar. La autorización se comprueba en backend, no solo en la interfaz; no se otorgan permisos generales sobre reportes ajenos.

Mantener JPEG/PNG, 10 MiB de entrada y resultado, multipart 11 MiB, máximo 16 millones de píxeles y 8192 por lado, nombre de hasta 128 y descripción de hasta 300 puntos Unicode, firma y decodificación completa, saneamiento de EXIF/GPS. Aplicar las mismas reglas al nuevo flujo. No confundir saneamiento con anonimización de rostros/matrículas. Bucket privado, acceso autenticado por backend, credenciales fuera del código, logs sin imágenes, URLs o secretos. Registrar actor real, referencia de trabajo e incidencia, acción e instante, y conservar los eventos actuales de alta y baja de adjuntos. El contrato de los nuevos eventos se coordinará con [DD-009](DD-009-auditoría.md), que define su entrega asíncrona e idempotente. El acceso a auditoría no concede acceso al contenido de las fotografías.

### 7.6. Operación y despliegue

Reutilizar [configuración](../../backend/.env.example) y [despliegue](../deployment.md): `AWS_ENDPOINT_URL_S3`, `AWS_REGION`, `STORAGE_BUCKET` y credenciales estándar AWS como secretos. Bucket privado `incident-evidence` según ADR-004; separar entornos. No se requiere nuevo servicio ni migración de proveedor. SLI propuestos: latencia de subida/descarga, tasa de 503, compensaciones fallidas, huérfanos, memoria y consumo de almacenamiento. SLO y costes numéricos pendientes de medición; verificar cuota y condiciones de Neon en entorno autorizado. Dimensionar memoria y concurrencia. Cualquier futuro cambio de proveedor necesitará ADR sustitutivo y plan de migración/reversión; no se presume necesario en esta entrega.

## 8. Decisiones y trade-offs

| Decisión propuesta                                     | Beneficio                                   | Coste / consecuencia                            | ¿Requiere ADR?                                                          |
| ------------------------------------------------------ | ------------------------------------------- | ----------------------------------------------- | ----------------------------------------------------------------------- |
| Mantener Neon Object Storage                           | Evita migración y reutiliza integración     | Dependencia y cuotas del proveedor              | No nuevo; referenciar ADR-004 aceptado                                  |
| Mantener saneamiento, mediación y borrado lógico       | Conserva privacidad, límites y trazabilidad | CPU, memoria, objetos históricos y compensación | No nuevo; referenciar ADR-015 y DD-003                                  |
| Separar evidencias de ejecución de adjuntos de Report  | Preserva procedencia y congelación          | Nuevo modelo/contrato y autorización            | Sí, valorar ADR de ampliación al aprobar modelo y permisos con F01      |
| Reutilizar bucket/SDK                                  | Evita infraestructura adicional             | Compartir recursos y dimensionar carga          | No si se mantienen garantías de ADR-004/015                             |
| Limitar acceso técnico a asignación propia o de equipo | Mínimo privilegio                           | Dependencia del flujo de trabajo y revocación   | Coordinar con ADR-009/010; registrar cambios relevantes de autorización |

Los ADR-004 y ADR-015 continúan vigentes. Una vez aprobada e implementada la ampliación, actualizaremos DD-003 con un enlace a este diseño y el nuevo flujo.

## 9. Plan de implementación y migración

1. Validar con el equipo y el cliente la continuidad de Neon y la ampliación a evidencias técnicas.
2. Acordar con F01 recurso padre, autorización por asignación, estados de escritura, límite por trabajo y política de lectura histórica/baja. Registrar ADR si cambia una decisión arquitectónica.
3. Diseñar contrato aditivo y migración Flyway de metadatos; reutilizar almacenamiento y saneamiento, probar regresión de reportes y nuevas carreras de asignación.
4. Incorporar controles de fotos en la interfaz del trabajo técnico tras implementar el backend; no habilitarlos antes. Evaluar pruebas locales y cloud autorizadas; documentar resultados.
5. Desplegar incrementalmente. Revertir la nueva ruta/interfaz si falla, conservar metadatos y objetos históricos, no destruir el bucket ni borrar datos para revertir. Definir reversión de esquema compatible antes de ejecutar migraciones.

**Dependencias:** F01, ADR-009/010, DD-002, normalización de reportes (DD-006), S03 y publicación de acontecimientos (DD-009). **Impacto en versiones anteriores:** sin cambio del contrato de adjuntos de reportes ni traslado de imágenes existentes. La migración de proveedor no aplica al diseño elegido; una migración de esquema aditiva podrá ser necesaria para evidencias técnicas y se concretará al definir F01.

## 10. Estrategia de verificación y evaluación

| Requisito      | Prueba/experimento                                                           | Entorno y datos                                                                                             | Métrica / umbral                                                                        | Evidencia esperada                                                      |
| -------------- | ---------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------- | ----------------------------------------------------------------------- |
| RF05           | Formato, dimensiones, tamaños, EXIF/GPS y corruptos                          | `ImageSanitizerTest`, imágenes sintéticas; ampliar al nuevo flujo                                           | Límites vigentes/propuestos iguales; rechazo de inválidas                               | CI y tests                                                              |
| RF02/RF06/RF13 | Técnico propio, equipo vigente, otro técnico, revocado, coordinador y global | Testcontainers, JWT, asignaciones sintéticas                                                                | 0 accesos o escrituras no autorizados; autor correcto                                   | Pruebas de integración nuevas y regresión `AttachmentServicePostgresIT` |
| RF05/RQ-E1     | Subidas simultáneas y reasignación durante PUT                               | PostgreSQL + doble S3                                                                                       | ≤5 activas por reporte y, si se aprueba, trabajo; revocación revalidada                 | CI y trazas saneadas                                                    |
| RF26/RQ-E2     | Fallo de PUT, commit o compensación                                          | Doble S3 y PostgreSQL                                                                                       | Reporte/trabajo permanece; sin falso éxito; compensación intentada                      | Tests y logs                                                            |
| O2/O4          | Reasociar reporte, finalizar trabajo y borrar lógicamente                    | Integración con datos sintéticos                                                                            | FK y objeto conservados; recurso inactivo no descargable; política histórica comprobada | Tests                                                                   |
| RQ-E3          | Carga concurrente con imágenes de distintos tamaños                          | Entorno autorizado y datos sintéticos                                                                       | p95/p99, RAM y error; umbral nuevo pendiente                                            | Informe                                                                 |
| RC-E1          | PUT/GET/DELETE compensatorio reales                                          | `NeonAttachmentStorageIT`, perfil `neon-storage`, `NEON_STORAGE_TEST_AUTHORIZED=true`, bucket no productivo | Bytes verificados y limpieza de claves temporales; acceso privado                       | Resultado fechado sin secretos                                          |

Las pruebas locales y de CI permitirán verificar el dominio, el saneamiento, los contratos y los fallos simulados. Para comprobar la conectividad, los permisos efectivos del bucket, las cuotas, la latencia y el coste serán necesarias pruebas autorizadas contra el proveedor. Las pruebas ordinarias no utilizarán credenciales remotas. Véase [DD-003](DD-003-evidencias.md) y [desarrollo](../development.md#verificación-del-backend). Las pruebas de la ampliación todavía están pendientes.

## 11. Riesgos, hipótesis y cuestiones abiertas

| ID  | Tipo      | Descripción                                                                          | Impacto                    | Acción y responsable propuesto                                                |
| --- | --------- | ------------------------------------------------------------------------------------ | -------------------------- | ----------------------------------------------------------------------------- |
| H-1 | Hipótesis | Neon sigue siendo suficiente para el volumen de fotografías de ciudadanos y técnicos | Coste/capacidad            | Backend/operación: verificar cuota, latencia y permisos en entorno autorizado |
| R-1 | Riesgo    | Fallo de compensación o caída deja objetos huérfanos                                 | Coste/consistencia         | Responsable S03: conciliación controlada y métricas                           |
| R-2 | Riesgo    | Borrado lógico conserva objetos con datos personales                                 | Privacidad                 | Equipo/seguridad: acordar retención y purgado fuera de este alcance           |
| R-3 | Riesgo    | Cambio de asignación durante subida o descarga                                       | Privacidad                 | Responsable F01/backend: revalidación, bloqueo y pruebas de carrera           |
| R-4 | Riesgo    | Saneamiento concurrente agota memoria                                                | Disponibilidad             | Operación: dimensionar y medir                                                |
| Q-1 | Pregunta  | Recurso padre definitivo, estados de escritura, política de baja y acceso histórico  | Bloquea ampliación técnica | Responsable F01 y revisor: acordar antes de implementar                       |
| Q-2 | Pregunta  | Confirmación del máximo de cinco por trabajo y nombre del modelo/contrato            | Alcance del nuevo flujo    | Equipo/backend: validar con diseño F01                                        |
| Q-3 | Pregunta  | SLO, cuotas, costes y condiciones de tratamiento de datos                            | Evaluación                 | Operación/seguridad: verificar cuenta y documentación del proveedor           |

La propuesta mantiene proveedor, formatos y borrado lógico. La migración se limita a los posibles cambios de esquema del nuevo flujo; no será necesario trasladar objetos.

## 12. Revisión y resultado

- **Revisión:** Mario Fernández Calderón, pendiente de realizar.
- **Propuesta:** mantener Neon, los límites y el borrado lógico; admitir fotografías ciudadanas y de ejecución técnica.
- **Resolución:** pendiente de validación. Los ADR-004 y ADR-015 siguen vigentes; DD-003 conserva la descripción del almacenamiento actual.
- **Decisiones nuevas:** registrar un ADR si la ampliación modifica el modelo o las reglas de autorización técnica de forma relevante.
