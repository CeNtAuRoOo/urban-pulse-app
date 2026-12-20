## Título

ADR-012: Gestión de usuarios, perfiles y administración

## Estado

Aceptado

## Fecha

2026-11-03 (ampliación aprobada el 04/11/2026).

## Ámbito

Gestión de usuarios, perfiles y administración

## Contexto

Separar edición del perfil propio y administración de otras cuentas.

## Opciones consideradas

El registro original distingue perfil y administración. No consta una evaluación comparativa formal.

## Decisión

El titular edita los campos permitidos del perfil. ADMIN consulta y administra cuentas mediante DTO específicos. Los nombres se validan por puntos de código y se excluyen hash, códigos y metadatos de seguridad. El directorio devuelve resúmenes sin correo. El titular y ADMIN recorren los episodios mediante recursos independientes por cursor. El cambio de actividad bloquea al actor y al titular en orden UUID y vuelve a comprobar identidad y privilegios.

Al desactivar una cuenta se protege al último ADMIN activo y verificado. La misma transacción retira las asignaciones individuales y las colectivas que pierden su último ejecutor elegible. Si queda otro miembro, el trabajo continúa con su aceptación original. La reactivación conserva el historial y exige una nueva asignación para recuperar un trabajo retirado.

## Consecuencias

Las actualizaciones administrativas coordinan bloqueos y protegen al último administrador activo verificado, incluso con solicitudes concurrentes. [Contrato de Usuarios](../api/backend/paths/usuarios.yaml).
