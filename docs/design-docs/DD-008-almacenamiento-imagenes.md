# DD-008 — Revisión del almacenamiento externo y ampliación de evidencias técnicas

| Metadato                | Valor                                                                                                                                                                                                                                                                                                                                                                                                                                |
| ----------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| Estado                  | Borrador                                                                                                                                                                                                                                                                                                                                                                                                                             |
| Autoría                 | Grupo 18 — Mario Polaino Blanco                                                                                                                                                                                                                                                                                                                                                                                                      |
| Fecha / última revisión | 2026-11-30                                                                                                                                                                                                                                                                                                                                                                                                                           |
| Iteración               | Iteración 2 — Evolución funcional y arquitectónica de UrbanPulse — fase de diseño                                                                                                                                                                                                                                                                                                                                                    |
| Revisores               | Miembros de UrbanPulse y el profesor                                                                                                                                                                                                                                                                                                                                                                                                 |
| Enlaces                 | [DD-006](DD-006-duplicados.md), [DD-009](DD-009-auditoría.md), [DD-003](DD-003-evidencias.md), [ADR-004](../adr/ADR-004-neon-object-storage.md), [ADR-015](../adr/ADR-015-almacenamiento-evidencias.md), [ADR-009](../adr/ADR-009-rbac-departamentos-equipos.md), [ADR-010](../adr/ADR-010-ciclo-vida-y-asignaciones.md), [C4](../diagrams/README.md), [OpenAPI](../api/backend/paths/evidencias.yaml), [Pendientes](../pending.md). |

## 1. Resumen ejecutivo

El backend utiliza el almacén privado de fotografías de los reportes también para la ejecución municipal. Las decisiones de implementación se detallan en las secciones 7.2 a 7.5. La implementación del backend comprende ambos padres. Este documento mantiene el estado formal de borrador. Para los flujos vigentes de autorización y compensación véanse [DD-003](DD-003-evidencias.md) y [ADR-015](../adr/ADR-015-almacenamiento-evidencias.md).

## 2. Contexto y problema

El [ADR-004](../adr/ADR-004-neon-object-storage.md) seleccionó Neon Object Storage el 11 de octubre de 2026 frente a Cloudinary y otros proveedores. El [ADR-015](../adr/ADR-015-almacenamiento-evidencias.md) y el [DD-003](DD-003-evidencias.md) recogen su implementación: bucket privado, FK obligatoria al reporte, saneamiento de imágenes, límites, autorización, compensación entre PostgreSQL y el almacén, y borrado lógico. [`ObjectStorageService`](../../backend/src/main/java/es/grupo18/urbanpulse/attachment/service/ObjectStorageService.java) utiliza `S3Client` para subir, descargar y compensar objetos.

Las fotografías del trabajo municipal no son necesariamente evidencias del reporte ciudadano. La escritura sobre los adjuntos del reporte se congela fuera de `REPORTED` y `AWAITING_INFORMATION`; el rol `TECHNICIAN` por sí solo no concede acceso a expedientes ni a fotos de terceros. Reutilizar la ruta actual ampliando sus permisos mezclaría la procedencia de las evidencias y rompería estas reglas.

El enunciado pide almacenamiento externo y cita Cloudinary como ejemplo. Como Neon ya cubre ese requisito, no planteamos cambiar de proveedor. Las fotografías de trabajo comparten los límites y el borrado lógico de las fotografías ciudadanas. DD-003 documenta el flujo del reporte. El registro de cambios se integrará con el microservicio de [DD-009](DD-009-auditoría.md).

## 3. Objetivos, no objetivos y alcance

**Objetivos**

- O1. Justificar la continuidad de Neon Object Storage y enlazar las decisiones previamente registradas.
- O2. Preservar el contrato, las restricciones y la trazabilidad de las evidencias ciudadanas existentes.
- O3. Diseñar la ampliación para fotografías de ejecución técnica vinculadas a trabajos autorizados, sin hacer pasar esas evidencias por reportes ciudadanos.
- O4. Reutilizar saneamiento, almacenamiento privado, autorización, compensación y auditoría; aplicar las restricciones de formato, tamaño y borrado lógico también al nuevo flujo.

**No objetivos**

- N1. Sustituir Neon por Cloudinary, crear un nuevo microservicio de archivos o almacenar imágenes binarias en PostgreSQL.
- N2. Añadir formatos de vídeo/documentos, modificar los límites de los reportes o implementar URLs públicas.
- N3. Definir aquí todo el ciclo de asignación, aceptación, resolución o la arquitectura del servicio de auditoría.
- N4. Migrar objetos a otro proveedor o implementar el purgado físico.

**Dentro del alcance:** integración de almacenamiento vigente; diseño de evidencias de ejecución, sus referencias, permisos, contratos de la API y pruebas.

**Fuera del alcance:** migración de objetos existentes, cambios de proveedor, retención física y reconciliación productiva (S03), diseño completo de F01 y otros microservicios.

## 4. Requisitos y drivers arquitectónicos

Los RF proceden del enunciado; los RQ, RC y prioridades son propuestas. Los límites de DD-003 se aplican tanto a los reportes como a las evidencias técnicas.

| ID    | Tipo        | Necesidad / escenario                        | Criterio de aceptación y evidencia                                                                                                | Prioridad |
| ----- | ----------- | -------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------- | --------- |
| RF05  | Funcional   | Fotografías válidas y almacenamiento externo | Pruebas de JPEG/PNG, tamaño y dimensiones; metadatos SQL sin binario; objeto privado                                              | Alta      |
| RF06  | Funcional   | Consultar evidencias autorizadas             | Titular y personal con permiso obtienen solo recursos de su ámbito                                                                | Alta      |
| RF13  | Funcional   | Aportar evidencia del trabajo técnico        | Técnico autorizado sube foto vinculada a trabajo propio o de equipo; se registra autor y procedencia                              | Alta      |
| RF02  | Funcional   | Acceso por rol y asignación                  | Técnico sin asignación, con pertenencia revocada o de otro equipo no obtiene ni modifica evidencia ajena; pruebas de concurrencia | Alta      |
| RF26  | Funcional   | Indisponibilidad del almacén                 | Fallo de subida no elimina ni impide crear reporte previamente registrado; error explícito y reintento autorizado                 | Alta      |
| RQ-E1 | Calidad     | Subidas concurrentes                         | Cinco fotografías activas por reporte y cinco por asignación. Dos subidas simultáneas al último hueco producen una sola alta.     | Alta      |
| RQ-E2 | Calidad     | PUT correcto y confirmación SQL fallida      | Rollback confirmado permite compensar. Commit incierto obliga a conservar y conciliar                                          | Alta      |
| RQ-E3 | Calidad     | Carga de imágenes cercanas al límite         | Medir p95/p99, memoria y errores en pruebas de carga; umbral/SLO pendiente tras línea base                                        | Media     |
| RC-E1 | Restricción | Privacidad y compatibilidad                  | Bucket privado, backend autenticado, sin bytes en SQL ni claves públicas; regresión de ADR-004/015                                | Alta      |

## 5. Arquitectura actual y dependencias

- **C4.** [Contexto](../diagrams/c4-context.mmd) y [contenedores](../diagrams/c4-containers.mmd).
- **Flujo actual:** el cliente de la API crea el reporte mediante REST y después adjunta la imagen. Spring Boot valida acceso, sanea, ejecuta PUT en el bucket compatible S3 y confirma metadatos y auditoría en PostgreSQL. La descarga pasa por el backend autenticado. DD-003 es la referencia detallada del flujo.
- **Dependencias:** `attachment`, `shared.storage`, `reports`, `incidents`, [Outbox de auditoría](../events/producers.md), JWT, SDK AWS S3, Flyway y PostgreSQL. F01 ([pendientes](../pending.md)) recoge la ejecución y autorización implementadas; S03 conserva pendientes de retención/huérfanos. El uso del SDK AWS no implica que el proveedor sea Amazon S3.

## 6. Alternativas consideradas

| Alternativa | Descripción                                                                              | Ventajas                                                             | Inconvenientes / riesgos                                                                                         | Evidencia disponible                                                |
| ----------- | ---------------------------------------------------------------------------------------- | -------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------- |
| A           | Mantener Neon Object Storage y reutilizar el servicio para evidencias técnicas           | Reutiliza bucket, SDK, saneamiento y pruebas; no migra archivos      | Dependencia del proveedor y necesidad de diseñar permisos técnicos y consistencia SQL/S3                         | ADR-004/015, DD-003, código S3                                      |
| B           | Migrar a Cloudinary                                                                      | Funciones especializadas de transformación y distribución multimedia | Nuevas integraciones, migración y garantías por revalidar; funciones no requeridas para las fotografías actuales | Alternativa ya contemplada en ADR-004; sin benchmark comparativo    |
| C           | Otro almacenamiento compatible S3 (p. ej. Amazon S3 o R2)                                | Puede conservar el modelo de objetos y parte del SDK                 | Cambios de configuración, cuotas, compatibilidad y costes por comprobar                                          | Compatibilidad del diseño actual, no verificación de otro proveedor |
| D           | Mantener Neon, pero permitir a los técnicos escribir directamente en reportes ciudadanos | Menos cambios iniciales en rutas                                     | Confunde procedencia, obliga a romper congelación de reportes y puede exponer datos de terceros                  | Política de DD-003 y ADR-015                                        |

**Criterios de comparación:** privacidad, separación de responsabilidades, trazabilidad, compatibilidad, esfuerzo de migración, coste de operación y disponibilidad.

Elegimos A. No hay ningún requisito nuevo de transformación de imágenes que justifique cambiar Neon. Cada evidencia técnica referencia su asignación en `work_evidence`. Ambos flujos comparten el saneamiento de imágenes y el cliente de almacenamiento. Así se conservan los contratos del reporte y se evita una migración de objetos. La comparación se basa en los requisitos y el código, no en mediciones comparativas de costes o rendimiento.

## 7. Diseño propuesto

### 7.1. Visión y diagramas C4

- **L1:** sin cambio de proveedor ni de actores respecto al C4 existente; el técnico utiliza el servicio mediante UrbanPulse.
- **L2:** el frontend Expo se comunica con el backend Spring Boot. Los metadatos y la Outbox residen en PostgreSQL y los objetos en el bucket privado Neon. RabbitMQ entrega los eventos al servicio de auditoría, que mantiene su propia base de datos. El [C4 vigente](../diagrams/README.md) delimita estas responsabilidades.
- **L3:** mantener `AttachmentController`, `AttachmentService`, `ImageSanitizer`, `AttachmentRepository`, `ObjectStorageService` para reportes. `WorkEvidenceController` y `WorkEvidenceService` reutilizan el saneamiento y el almacén en el módulo `attachment`. La autorización del trabajo utiliza `MunicipalContext`.

```mermaid
sequenceDiagram
  actor T as Técnico autorizado
  participant F as Cliente Expo
  participant B as Backend: evidencias de trabajo
  participant D as PostgreSQL
  participant S as Neon Object Storage
  T->>F: Adjuntar evidencia a trabajo asignado
  F->>B: POST de evidencia de la asignación aceptada
  B->>D: Validar asignación activa y permisos
  B->>B: Validar y sanear fotografía
  B->>S: PUT clave opaca
  alt Fallo del almacén
    S-->>B: Error
    B-->>F: 503, trabajo permanece
  else Objeto almacenado
    S-->>B: OK
    B->>D: Bloquear y revalidar ámbito, estado y límite, y persistir autor, metadatos y evento en Outbox
    alt Confirmación SQL correcta
      D-->>B: Commit
      B-->>F: 201
    else Resultado de confirmación incierto
      B->>D: Consultar referencia en otra transacción
      B->>B: Conservar objeto y registrar incertidumbre
      B-->>F: Error de confirmación
    else Fallo o cambio de asignación
      D-->>B: Rollback
      B->>S: DELETE compensatorio
      B-->>F: Error correspondiente
    end
  end
```

La transacción de metadatos de ambos flujos guarda el evento en la Outbox. La publicación y el almacenamiento definitivo en auditoría son asíncronos. Los eventos de alta y baja identifican la fotografía y su padre y omiten el contenido, el nombre del archivo y la clave de almacenamiento. Véase la [matriz de eventos](../events/producers.md).

### 7.2. Interfaces y contratos

El prefijo sigue siendo `/api/v1`. [Contrato actual de evidencias](../api/backend/paths/evidencias.yaml):

| Operación vigente                                            | Finalidad                                                  |
| ------------------------------------------------------------ | ---------------------------------------------------------- |
| `POST /reports`                                              | Registrar reporte y expediente, independiente de la subida |
| `POST /reports/{reportId}/attachments`                       | Subir multipart; 201 y Location                            |
| `GET /reports/{reportId}/attachments`                        | Listar evidencias activas, hasta 5                         |
| `GET /reports/{reportId}/attachments/{attachmentId}`         | Metadatos autorizados                                      |
| `GET /reports/{reportId}/attachments/{attachmentId}/content` | Descargar contenido privado                                |
| `DELETE /reports/{reportId}/attachments/{attachmentId}`      | Baja lógica, 204; repetición 404                           |

**Contrato implementado bajo /api/v1.** La ruta identifica el expediente y la asignación. El servidor comprueba además que cada fotografía pertenezca al trabajo indicado.

| Operación implementada                                                                      | Resultado                                                |
| ------------------------------------------------------------------------------------------- | -------------------------------------------------------- |
| `POST /incidents/{incidentId}/assignments/{assignmentId}/attachments`                       | Multipart, 201 + Location                                |
| `GET /incidents/{incidentId}/assignments/{assignmentId}/attachments`                        | Metadatos activos, 200                                   |
| `GET /incidents/{incidentId}/assignments/{assignmentId}/attachments/{attachmentId}`         | Metadatos de una evidencia, 200                          |
| `GET /incidents/{incidentId}/assignments/{assignmentId}/attachments/{attachmentId}/content` | Bytes privados, 200                                      |
| `DELETE /incidents/{incidentId}/assignments/{assignmentId}/attachments/{attachmentId}`      | Baja lógica, 204 cuando el estado y permisos lo permitan |

Ejemplo del DTO para una evidencia técnica:

```json
{
  "id": "019a6fb0-1234-7000-8000-000000000002",
  "assignmentId": "019a6fb0-1234-7000-8000-000000000001",
  "uploadedBy": "019a6fb0-1234-7000-8000-000000000003",
  "fileName": "reparacion.jpg",
  "contentType": "image/jpeg",
  "sizeBytes": 245870,
  "description": null,
  "createdAt": "2026-11-30T10:00:00Z"
}
```

No se devuelven claves de almacenamiento ni URLs públicas. El personal autorizado recibe el UUID del autor. Las respuestas privadas incluyen `Cache-Control: no-store`. La API utiliza los códigos del proyecto, con 400 para petición inválida, 401/403 para autenticación y autorización, 404 para recurso inexistente o fuera del ámbito, 409 para estado congelado o límite, 413 para tamaño, 422 para formato o descripción y 503 para fallo externo. POST no es idempotente por defecto. Si se pierde la respuesta de una subida, se consultará la colección antes de reintentar para evitar crear otra evidencia por error. [Operaciones de evidencias](../api/backend/paths/evidencias.yaml).

### 7.3. Modelo y gestión de datos

Se conserva `Attachment.report_id` obligatorio, autor, `storage_key` única, metadatos y `deletedAt`, según [DD-003](DD-003-evidencias.md). La reasociación del reporte mantiene sus fotografías y la procedencia sin mover objetos, tal como se describe en [DD-002](DD-002-expediente.md) y [DD-006](DD-006-duplicados.md).

V1 define `work_evidence` con FK a `assignments`. La incidencia se obtiene a través de la asignación. WorkEvidence proyecta los metadatos y excluye la clave interna y la información de baja.

```mermaid
erDiagram
  INCIDENT ||--o{ REPORT : agrupa
  REPORT ||--o{ ATTACHMENT : evidencia_ciudadana
  USER ||--o{ ATTACHMENT : aporta
  INCIDENT ||--o{ ASSIGNMENT : trabajo
  ASSIGNMENT ||--o{ WORK_EVIDENCE : evidencia
  USER ||--o{ WORK_EVIDENCE : autor_real
```

La clave privada usa el prefijo work/ y un UUID opaco. Cada asignación admite cinco fotografías activas con independencia del límite del reporte. La baja conserva la fila y el objeto. Retención, purgado y reconciliación permanecen en S03.

### 7.4. Fallos, concurrencia y resiliencia

La aplicación valida, sanea y transfiere sin mantener una transacción SQL. La confirmación adquiere el bloqueo compartido de organización y bloquea la cuenta y el expediente. Comprueba la asignación aceptada, la elegibilidad actual y las plazas antes de insertar. El bloqueo del expediente serializa las altas con la retirada, sustitución y resolución. La misma transacción registra `TECHNICAL_EVIDENCE_CREATED`. La baja lógica registra `TECHNICAL_EVIDENCE_DELETED`.

Un fallo de PUT devuelve 503. Tras un rollback confirmado se intenta borrar exclusivamente la clave recién creada. Si falla la compensación se registra la clave opaca y se conserva el error original. Ante una confirmación SQL incierta se consulta la referencia en otra transacción y se conserva el objeto incluso en ausencia de referencia inmediata. El almacén y PostgreSQL tienen confirmaciones independientes. Los tiempos de espera del SDK no constituyen un SLO HTTP.

### 7.5. Seguridad

Las fotografías actuales conservan sus permisos y congelación: titular y personal global según estado; coordinador vigente lee reportes `VALIDATED` de su departamento con redacción donde procede; técnico sin otro permiso no adquiere acceso a fotografías de ciudadanos por pertenecer a un departamento. Un marcador público nunca concede acceso.

El técnico elegible lee las fotografías de su trabajo activo y puede subirlas después de la aceptación. Puede retirar las propias mientras conserve esa competencia. ADMIN y coordinación competente pueden retirar durante el trabajo aceptado sin interés propio. OPERATOR tiene lectura. Personal global y coordinación conservan lectura histórica en su ámbito. La descarga revalida permiso y vigencia de la foto antes de responder. El técnico también puede consultar fotos de reportes validados del expediente activo con la autoría redactada.

Mantener JPEG/PNG, 10 MiB de entrada y resultado, multipart 11 MiB, máximo 16 millones de píxeles y 8192 por lado, nombre de hasta 128 y descripción de hasta 300 puntos Unicode, firma y decodificación completa, saneamiento de EXIF/GPS. Aplicar las mismas reglas al nuevo flujo. No confundir saneamiento con anonimización de rostros/matrículas. Bucket privado, acceso autenticado por backend, credenciales fuera del código, logs sin imágenes, URLs o secretos. Registrar actor real, referencia de trabajo e incidencia, acción e instante, y conservar los eventos actuales de alta y baja de adjuntos. El contrato de los nuevos eventos se coordinará con [DD-009](DD-009-auditoría.md), que define su entrega asíncrona e idempotente. El acceso a auditoría no concede acceso al contenido de las fotografías.

### 7.6. Operación y despliegue

El [diagnóstico local](../observability.md#fases-internas) ya separa tiempo de recodificación, PUT, descarga y compensación. Las incidencias de confirmación se investigan mediante `objectId` y la [conciliación de ambas clases de evidencia](DD-003-evidencias.md). La medición por operación no cuenta huérfanos ni determina la cuota del proveedor.

Reutilizar [configuración](../../backend/.env.example) y [despliegue](../deployment.md): `AWS_ENDPOINT_URL_S3`, `AWS_REGION`, `STORAGE_BUCKET` y credenciales estándar AWS como secretos. Bucket privado `incident-evidence` según ADR-004; separar entornos. No se requiere nuevo servicio ni migración de proveedor. SLI propuestos: latencia de subida/descarga, tasa de 503, compensaciones fallidas, huérfanos, memoria y consumo de almacenamiento. SLO y costes numéricos pendientes de medición; verificar cuota y condiciones de Neon en entorno autorizado. Dimensionar memoria y concurrencia. Cualquier futuro cambio de proveedor necesitará ADR sustitutivo y plan de migración/reversión; no se presume necesario en esta entrega.

## 8. Decisiones y trade-offs

| Decisión propuesta                                     | Beneficio                                   | Coste / consecuencia                            | ¿Requiere ADR?                                                          |
| ------------------------------------------------------ | ------------------------------------------- | ----------------------------------------------- | ----------------------------------------------------------------------- |
| Mantener Neon Object Storage                           | Evita migración y reutiliza integración     | Dependencia y cuotas del proveedor              | No nuevo; referenciar ADR-004 aceptado                                  |
| Mantener saneamiento, mediación y borrado lógico       | Conserva privacidad, límites y trazabilidad | CPU, memoria, objetos históricos y compensación | No nuevo; referenciar ADR-015 y DD-003                                  |
| Separar evidencias de ejecución de adjuntos de Report  | Preserva procedencia y congelación          | Nuevo modelo/contrato y autorización            | Sí, valorar ADR de ampliación al aprobar modelo y permisos con F01      |
| Reutilizar bucket/SDK                                  | Evita infraestructura adicional             | Compartir recursos y dimensionar carga          | No si se mantienen garantías de ADR-004/015                             |
| Limitar acceso técnico a asignación propia o de equipo | Mínimo privilegio                           | Dependencia del flujo de trabajo y revocación   | Coordinar con ADR-009/010; registrar cambios relevantes de autorización |

Los ADR-004 y ADR-015 continúan vigentes. DD-003 documenta las fotografías del reporte y remite a este diseño para las de ejecución.

## 9. Plan de implementación y migración

1. El backend comparte proveedor y saneamiento con los reportes.
2. La asignación delimita permisos y capacidad.
3. V1 crea tablas separadas para los metadatos técnicos y los adjuntos ciudadanos.
4. Queda pendiente integrar los controles de fotografía en el cliente de trabajo técnico y probarlos contra la API.
5. Desplegar incrementalmente. Revertir la nueva ruta/interfaz si falla, conservar metadatos y objetos históricos, no destruir el bucket ni borrar datos para revertir. Definir reversión de esquema compatible antes de ejecutar migraciones.

**Dependencias:** F01, ADR-009/010, DD-002, normalización de reportes (DD-006), S03 y publicación de acontecimientos (DD-009). **Impacto en versiones anteriores:** sin cambio del contrato de adjuntos de reportes ni traslado de imágenes existentes. Flyway V1 crea la tabla de evidencias de trabajo y sus índices.

## 10. Estrategia de verificación y evaluación

| Requisito      | Prueba/experimento                                                           | Entorno y datos                                                                                             | Métrica / umbral                                                                        | Evidencia esperada                                                      |
| -------------- | ---------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------- | ----------------------------------------------------------------------- |
| RF05           | Formato, dimensiones, tamaños, EXIF/GPS y corruptos                          | `ImageSanitizerTest`, imágenes sintéticas y flujo de trabajo en `ProcessingPostgresIT`                      | Rechazo de formatos y tamaños fuera de los límites compartidos                          | CI y tests                                                              |
| RF02/RF06/RF13 | Técnico propio, equipo vigente, otro técnico, revocado, coordinador y global | Testcontainers, JWT, asignaciones sintéticas                                                                | 0 accesos o escrituras no autorizados; autor correcto                                   | Pruebas de integración nuevas y regresión `AttachmentServicePostgresIT` |
| RF05/RQ-E1     | Subidas simultáneas y reasignación durante PUT                               | PostgreSQL + doble S3                                                                                       | Hasta cinco activas por reporte o asignación. Revocación comprobada al confirmar.       | CI y trazas saneadas                                                    |
| RF26/RQ-E2     | Fallo de PUT, commit o compensación                                          | Doble S3 y PostgreSQL                                                                                       | Padre intacto, sin falso éxito. Se conserva el objeto ante incertidumbre y se intenta compensar el rollback confirmado                      | Tests y logs                                                            |
| O2/O4          | Reasociar reporte, finalizar trabajo y borrar lógicamente                    | Integración con datos sintéticos                                                                            | FK y objeto conservados; recurso inactivo no descargable; política histórica comprobada | Tests                                                                   |
| RQ-E3          | Carga concurrente con imágenes de distintos tamaños                          | Entorno autorizado y datos sintéticos                                                                       | p95/p99, RAM y error; umbral nuevo pendiente                                            | Informe                                                                 |
| RC-E1          | PUT/GET/DELETE compensatorio reales                                          | `NeonAttachmentStorageIT`, perfil `neon-storage`, [consentimiento y entorno desechable](../../backend/README.md) | Bytes verificados y limpieza de claves temporales; acceso privado                       | Resultado fechado sin secretos                                          |

La suite local cubre saneamiento, autorización, límites concurrentes, revocación durante la transferencia y compensación. Emplea PostgreSQL/PostGIS y un doble del almacén. La conectividad, los permisos del bucket y las mediciones de latencia, cuotas y coste requieren un entorno remoto autorizado. [Pruebas del flujo técnico](../../backend/src/test/java/es/grupo18/urbanpulse/processing/ProcessingPostgresIT.java) · [Pruebas de compensación](../../backend/src/test/java/es/grupo18/urbanpulse/attachment/service/PhotoUploadTest.java).

## 11. Riesgos, hipótesis y cuestiones abiertas

| ID  | Tipo      | Descripción                                                                          | Impacto                                     | Acción y responsable propuesto                                                |
| --- | --------- | ------------------------------------------------------------------------------------ | ------------------------------------------- | ----------------------------------------------------------------------------- |
| H-1 | Hipótesis | Neon sigue siendo suficiente para el volumen de fotografías de ciudadanos y técnicos | Coste/capacidad                             | Backend/operación: verificar cuota, latencia y permisos en entorno autorizado |
| R-1 | Riesgo    | Fallo de compensación o caída deja objetos huérfanos                                 | Coste/consistencia                          | Responsable S03: conciliación controlada y métricas                           |
| R-2 | Riesgo    | Borrado lógico conserva objetos con datos personales                                 | Privacidad                                  | Equipo/seguridad: acordar retención y purgado fuera de este alcance           |
| R-3 | Riesgo    | Cambio de asignación durante subida o descarga                                       | Privacidad                                  | Responsable F01/backend: revalidación, bloqueo y pruebas de carrera           |
| R-4 | Riesgo    | Saneamiento concurrente agota memoria                                                | Disponibilidad                              | Operación: dimensionar y medir                                                |
| Q-1 | Resuelta  | Padre, escritura y lectura histórica                                                 | Asignación vigente y supervisión por ámbito | Secciones 7.2 y 7.5                                                           |
| Q-2 | Resuelta  | Capacidad y modelo                                                                   | Cinco activas por asignación                | WorkEvidence                                                                  |
| Q-3 | Pregunta  | SLO, cuotas, costes y condiciones de tratamiento de datos                            | Evaluación                                  | Operación/seguridad: verificar cuenta y documentación del proveedor           |

La incorporación de evidencias técnicas conserva proveedor, formatos y borrado lógico. Los objetos de los reportes mantienen su clave original.

## 12. Revisión y resultado

- **Revisión:** Mario Fernández Calderón, pendiente de realizar.
- **Propuesta:** mantener Neon, los límites y el borrado lógico; admitir fotografías ciudadanas y de ejecución técnica.
- **Resolución:** pendiente de validación. El [ADR-015](../adr/ADR-015-almacenamiento-evidencias.md) recoge la implementación para ambos tipos de fotografía y el [ADR-019](../adr/ADR-019-auditoria-integrada.md) la entrega de eventos. DD-003 describe el flujo ciudadano.
- **Decisiones nuevas:** registrar un ADR si la ampliación modifica el modelo o las reglas de autorización técnica de forma relevante.
