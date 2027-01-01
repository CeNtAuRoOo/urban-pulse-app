# ADR-019 — Propiedad, entrega y autorización de auditoría

## Estado y ámbito

Decisiones aceptadas por el propietario e implementadas en los dos servicios. Registro del 20/12/2026, sin fecha de aprobación original consignada. El equipo de backend mantiene esta decisión y los [contratos](../api/README.md). [DD-009](../design-docs/DD-009-auditoría.md) fue aceptado por el equipo según la confirmación del 31/12/2026. La validación docente de ese diseño y la preparación de un entorno externo siguen abiertas.

## 1. Propiedad de los datos

**Contexto.** Una solicitud puede modificar reportes, trabajo y organización con restricciones comunes. El registro general tiene otros lectores, privilegios y necesidades de disponibilidad.

**Decisión.** Mantener el backend modular para las reglas y transacciones municipales. Separar únicamente la ingesta y consulta de auditoría, con PostgreSQL, migraciones y permisos propios. El dominio conserva los datos operativos y la Outbox. El registro consultable pertenece a auditoría. Los UUID que cruzan el límite son referencias lógicas. El rol `AUDITOR` permite leer el registro general y carece de facultades de escritura por ese hecho.

**Alternativas y coste.** El registro local inicial simplificaba el arranque, pero unía la conservación y lectura a los privilegios de la aplicación municipal. Compartir tablas mantendría esa dependencia. La separación exige operar dos bases, dos procesos y un broker, con copias coordinadas. Partir también el dominio introduciría coordinación entre escrituras que hoy se resuelven en una transacción.

**Revisión.** La [V1 municipal](../deployment.md) crea únicamente la Outbox. `ProcessingMigrationPostgresIT` comprueba la ausencia del registro municipal y la validez de las reservas. La [equivalencia de historiales](../testing.md#equivalencia-y-reglas-locales) se verificó con seis recorridos antes de retirar la lectura antigua.

## 2. Entrega y consistencia

**Contexto.** Una orden confirmada debe dejar un hecho durable aunque falle RabbitMQ. Enviar antes del commit expondría cambios revertidos. Enviar después sin Outbox permitiría perder el hecho al interrumpirse el proceso.

**Decisión.** Registrar el hecho en la misma transacción del dominio. Un publicador del backend reserva y envía fuera de la petición. Exige enrutamiento y confirmación. El consumidor valida [versión y contenido](../events/README.md), confirma la transacción local y admite reentregas idénticas por UUID. Una colisión de contenido se aísla. Actualizar primero lectores capaces de procesar todas las versiones aún en circulación.

**Consecuencias.** Entrega al menos una vez bajo recuperación de la infraestructura, conservación de datos y tratamiento de la cuarentena. Una confirmación perdida puede duplicar el envío. El registro tiene una fila por hecho aceptado. No hay orden total de transporte ni plazo garantizado de visibilidad. Ante una caída del broker las escrituras locales pueden continuar y las lecturas reflejan lo ya ingerido. Si falla la base municipal, la orden falla. Si falla la base de auditoría, fallan sus lecturas y la ingesta puede terminar en cuarentena.

**Revisión.** Comprobar acumulación, antigüedad, retornos y DLQ, contrastando identidad y contenido entre ambos almacenes. `AuditOutboxPostgresIT`, `AuditServiceIT` y el [ensayo con imágenes](../../tools/integration/integration-e2e.mjs) cubren transacción, duplicado, interrupción y recuperación. Antes de retirar un lector revisar Outbox, reservas, colas, DLQ y copias restaurables.

## 3. Autorización en el momento de la consulta

**Contexto.** Desactivar una cuenta, cerrar una pertenencia o reasignar un trabajo puede revocar el permiso aunque el token siga dentro de plazo. Una réplica de roles quedaría desfasada. Compartir JWT y acceso SQL duplicaría reglas y privilegios.

**Decisión.** Delegar la identidad y el ámbito al backend por [REST interno](../api/internal/openapi.yaml), con Bearer original y credencial técnica distinta. Revalidar antes de entregar el resultado y descartar datos ante revocación, contexto inválido o dependencia fallida. La ingesta sigue siendo independiente de este intercambio.

**Alternativas.** La API pública de perfil expondría información innecesaria y el detalle del reporte no proporciona todas las capacidades y etiquetas requeridas. El adaptador interno reutiliza las reglas del dominio sin replicar la identidad, compartir la clave JWT ni añadir un segundo pool de conexiones.

**Consecuencias.** Una lectura protegida satisfactoria necesita dos consultas de autorización en el caso estable. Se admite una repetición local con contexto actualizado y una tercera comprobación. La última respuesta válida fija la decisión. No hay instantánea distribuida. Con el backend caído no se devuelven datos protegidos, aunque el registro local esté disponible. La proyección funcional se ciñe a la asociación actual y a sus capacidades.

**Revisión.** `AuditAccessPostgresIT`, `AuditServiceIT` y el ensayo integrado prueban límites, denegación y cambios de contexto. Reevaluar si cambian la política de visibilidad, el tamaño del contexto o el coste de la dependencia. Para salir del ensayo local se requieren aislamiento de red y TLS, gestión y rotación de credenciales, restauración coordinada y validación de la topología, carga y retención por el equipo responsable. Los [diagramas](../diagrams/README.md) y el [procedimiento operativo](../operations.md) delimitan lo verificado localmente.
