# DD-003 — Evidencias privadas y consistencia SQL/S3

Descripción retrospectiva del flujo de fotografías. El backend comparte con Reportes la autorización del detalle y aplica la política de escritura del reporte y conserva la autoría real en SQL. La representación pública solo identifica al informante original si fue quien subió el archivo. El servicio comprueba el permiso antes de la descarga y de nuevo al construir la respuesta, sin mantener una transacción durante la transferencia desde el almacén.

## Autorización y congelación

El titular y el personal global autorizado pueden consultar y gestionar evidencias según el estado del reporte. La coordinación del departamento responsable y el técnico elegible del trabajo vigente pueden consultar metadatos y contenido de reportes VALIDATED. Al ocultar al informante, `uploadedBy` vale `null` y el nombre se sustituye por `evidencia.jpg` o `evidencia.png` según el formato. Se aplica a listado, detalle y Content-Disposition. Una descripción o la propia imagen aún pueden identificar a una persona. Alta y baja admiten REPORTED y AWAITING_INFORMATION. En los demás estados se devuelve 409 ATTACHMENTS_FROZEN. El servicio revalida bajo bloqueo al confirmar. La lectura de material activo conserva la autorización del detalle privado. Un marcador público en el mapa nunca concede acceso a las fotografías.

## Validación y memoria

Solo JPEG (.jpg y .jpeg) y PNG, determinados por firma y decodificación completa, sin confiar en extensión o MIME declarado. Entrada y resultado tienen límites independientes de **10 MiB (10485760 bytes)**. Multipart admite 11 MiB por petición para su sobrecoste y guarda las partes en disco; la aplicación vuelve a limitar la lectura, también en llamadas internas. El exceso de tamaño devuelve 413 ATTACHMENT_TOO_LARGE. Una estructura multipart mal formada produce 400. Tomcat permite descartar hasta 12 MiB para poder devolver el error ante excesos próximos al umbral. Una conexión interrumpida o una carga muy superior puede cortarse antes de recibir respuesta.

Antes de decodificar se comprueba un máximo de **16 millones de píxeles** y **8192 por lado**. Sustituye el antiguo techo de 40 millones: dos rasters de cuatro bytes por píxel pueden consumir unos 128 MB, además de buffers y sobrecoste del decodificador. No equivale a una cuota global de RAM; dimensionamiento y límites de concurrencia del despliegue siguen siendo necesarios. La caché del escritor se acota antes de aceptar bytes, evitando crecer hasta un resultado ilimitado.

Se rechazan advertencias de decodificación, truncamientos, formatos incompatibles y CRC/chunks PNG inválidos. Se recodifican únicamente píxeles en un raster limpio, sin copiar EXIF/GPS, texto ni perfiles originales; PNG conserva alfa. JPEG puede perder algo de calidad por la recodificación. La descripción admite 300 puntos Unicode, coincidiendo con PostgreSQL y OpenAPI. El nombre descarta rutas, controles y caracteres de formato; limita a 128 puntos Unicode y conserva extensiones fotográficas. Un nombre vacío se convierte en attachment, nunca en ruta ni clave S3.

## Persistencia y concurrencia

La migración inicial [V1](../../backend/src/main/resources/db/migration/V1__initial_schema.sql) crea attachments con report_id obligatorio, FK RESTRICT a reporte/autor, storage_key única, checks de formato/tamaño/fechas/nombre e índice parcial de activas ordenadas.

Un reporte admite **cinco evidencias activas en total**, sumando todos sus autores. Flujo de alta:

1. Comprobar cuenta, visibilidad, estado y plazas en una transacción corta, antes de decodificar o enviar bytes a S3.
2. Leer, validar y sanear; subir al bucket fuera de SQL.
3. En nueva transacción, revalidar cuenta bloqueando la cuenta, la incidencia y el reporte en ese orden. Se comprueba de nuevo que el reporte pertenece a esa incidencia. Revalidar estado de escritura; contar activas, rechazar la sexta con 409 ATTACHMENT_LIMIT_REACHED, insertar metadatos y hecho en Outbox.
4. Esperar la confirmación SQL. `PhotoUpload` solo intenta compensar con DELETE si la escritura no llegó a comenzar o existe evidencia suficiente de rollback. Una desconexión al confirmar puede ocultar un commit correcto. Se conserva el objeto, incluso si una comprobación independiente todavía no ve la referencia o falla. Un PUT de resultado incierto también se concilia sin borrado automático.

Ante `503 ATTACHMENT_STORAGE_ERROR`, volver a consultar la colección antes de repetir la carga. Para conciliar, localizar en el registro restringido `PHOTO_PUT_UNKNOWN`, `PHOTO_COMMIT_UNKNOWN` o `PHOTO_COMPENSATION_FAILED`. El campo `objectId` conserva solo el UUID aleatorio. Una vez resuelta la transacción, buscar el identificador en ambas clases de metadatos, incluidas las bajas. En el almacén del mismo entorno comprobar el UUID para adjuntos y `work/<UUID>` para evidencias de trabajo. Si persiste la incertidumbre, conservarlo. La retención y cualquier depuración manual requieren una decisión del responsable de datos.

El método suspende transacciones externas para que la confirmación termine antes de devolver éxito. El bloqueo del padre y del reporte coordina instancias y también las bajas. Si falla la compensación, conserva la causa primaria y la excepción suprimida; registra un evento interno con clave opaca y tipos de error para reconciliación, nunca en respuestas públicas. No hay atomicidad distribuida: una caída de proceso o limpieza fallida puede dejar un objeto huérfano.

## Baja, auditoría y descarga

DELETE establece deletedAt una sola vez y conserva fila, autor, FK y objeto S3. Una repetición devuelve 404 y mantiene el estado final; no hay restauración HTTP. La baja libera una plaza y queda excluida de colección, detalle y contenido.

`ATTACHMENT_CREATED` y `ATTACHMENT_DELETED` identifican adjunto, reporte y la incidencia asociada en ese momento. Ante una reasociación, la foto sigue al reporte. Los hechos anteriores conservan la referencia histórica del expediente. Las evidencias técnicas pertenecen a la asignación. La [matriz de eventos](../events/producers.md) describe el sobre de ambos tipos y su proyección. La limpieza de cuentas excluye a sus autores históricos.

La descarga autoriza y proyecta metadatos en SQL antes de acceder a S3, sin mantener transacción durante la transferencia. Lee como máximo 10 MiB más un byte dentro del transformador síncrono del SDK y comprueba la longitud respecto a SQL. Antes de devolver los bytes repite la autorización y la proyección del nombre. Si cambió el acceso o se eliminó la evidencia, descarta el contenido. Los fallos S3 producen 503 saneado; nunca se descargan objetos de una evidencia ya eliminada o inaccesible en la comprobación inicial.

## Configuración y verificación

Se conservan StorageProperties, AWS_ENDPOINT_URL_S3, AWS_REGION, STORAGE_BUCKET y las credenciales estándar AWS. StorageConfig usa path-style y tiempos máximos de 60 segundos por llamada y 30 por intento. El bucket es privado y el frontend solo usa el backend autenticado.

Las pruebas de imágenes construyen muestras sintéticas con EXIF/GPS y chunks PNG. AttachmentServicePostgresIT usa JWT firmado, HTTP/MVC, PostgreSQL 18 Testcontainers y un doble S3; verifica capacidad, carreras entre autores, compensación, confirmación SQL incierta, redacción y autorización. Un servidor local que interrumpe la entrega de bytes permite comprobar el límite de tiempo dentro del SDK. Véase [Desarrollo](../development.md#verificación-del-backend) para resultados fechados.

Solo el perfil manual `neon-storage` con consentimiento explícito y entorno desechable puede ejecutar la prueba externa de escritura y borrado. Se verifica la ausencia con 404 y `NoSuchKey`. [Condiciones y exclusiones](../../backend/README.md). Las pruebas ordinarias usan dobles y recursos locales.

[ADR-015](../adr/ADR-015-almacenamiento-evidencias.md) · [Contrato de evidencias](../api/backend/paths/evidencias.yaml) · [Retención y huérfanos](../pending.md#seguridad).

Las fotografías de ejecución se guardan por asignación con su propio límite y su propia autorización. Ambos flujos comparten `PhotoUpload`, `PreparedPhoto`, `ImageSanitizer` y `ObjectStorageService`. [Evidencias de trabajo](DD-008-almacenamiento-imagenes.md).
