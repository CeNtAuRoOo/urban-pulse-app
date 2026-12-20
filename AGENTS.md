# Trabajar en UrbanPulse

## Antes de cambiar el proyecto

- Delimita el encargo y conserva los cambios previos del equipo. Si se solicita solo una propuesta, explica las opciones y espera la decisión antes de implementarla.
- Parte de [README.md](README.md), [CONTRIBUTING.md](CONTRIBUTING.md) y el [índice de documentación](docs/README.md). Consulta los requisitos de la iteración, los ADR y el diseño de la funcionalidad afectada.
- Contrasta el [modelo de dominio](docs/domain-model.md), los [contratos](docs/api/README.md), el código y las migraciones. Distingue lo implementado de las propuestas y de los [pendientes](docs/pending.md). Un borrador o una ruta de diseño no amplían el alcance.
- Mantén cambios pequeños y coherentes con el módulo. Reutiliza componentes y reglas de negocio. Justifica cualquier dependencia o tecnología nueva. Respeta `.editorconfig`, `.gitattributes` y las convenciones del lenguaje, incluidos UTF-8 y LF. Usa castellano en la documentación narrativa y conserva los identificadores técnicos del proyecto.

## Skills

- Descubre las skills locales en [`.agents/skills/`](.agents/skills/). Selecciona las pertinentes por el nombre y la descripción de cada `SKILL.md`. Lee sus instrucciones y las referencias que indiquen antes de aplicarlas. La incorporación de una skill no exige modificar este archivo.
- Complementa las locales con las del entorno cuando sean pertinentes. Utiliza sus nombres publicados, sin guardar rutas de caché personales. Si falta una skill necesaria, comunícalo y explica qué parte has podido cubrir. No la instales automáticamente.
- Las decisiones del proyecto prevalecen sobre las recomendaciones externas. Explica cualquier conflicto y la decisión aplicada. Las skills no autorizan cambios de alcance, arquitectura, contratos, servicios o dependencias. Stripe y Supabase requieren autorización expresa.

## Arquitectura y contratos

- `backend/` es el dominio municipal, organizado por módulos de negocio con Java, Spring Boot y PostgreSQL/PostGIS. Mantén HTTP y DTO en la frontera, las reglas y transacciones en los servicios y el acceso a datos en los repositorios. Reserva `shared` para responsabilidades realmente transversales.
- `audit-service/` tiene base y migraciones propias. El dominio guarda el cambio y su evento en Outbox en la misma transacción. RabbitMQ puede volver a entregar un evento. Preserva el UUID, la deduplicación y la distinción entre confirmación del broker e ingesta. El lector delega la autorización vigente en el dominio y deniega la consulta si no puede resolverla.
- Respeta la identidad y versión independientes de reporte e incidencia. Comprueba permisos globales, pertenencias vigentes y acceso al recurso padre. En escrituras concurrentes, conserva el orden de bloqueos y revalida antes del efecto. Un resultado SQL incierto no autoriza a borrar una fotografía.
- Revisa cada funcionalidad junto con su contrato. Edita las fuentes modulares de `docs/api/backend/` y, si corresponde, los contratos de `internal/` y `audit-service/` bajo `docs/api/`. Conserva rutas, paginación, errores, permisos y ejemplos coherentes con el servidor. Regenera los derivados con las [herramientas de OpenAPI](tools/openapi/README.md).
- Para cambios de eventos, consulta el [contrato de mensajería](docs/events/README.md). Mantén los mensajes históricos válidos. Sincroniza clases y esquemas con las herramientas del proyecto y adapta consumidores, pruebas y datos de ejemplo en el mismo cambio.
- Añade migraciones Flyway ordenadas en el servicio propietario. Conserva las ya aplicadas y los datos históricos. No uses `ddl-auto=update`. Para cambios de esquema, comprueba instalación limpia y actualización desde la versión anterior en bases desechables.

## Frontend

- Antes de modificar `frontend/` revisa el contrato, el backend, los flujos por rol y el sistema visual. Aplica las skills locales de diseño, integración, incidencias y control de calidad según el cambio. Usa las de diseño y pruebas del complemento Build Web Apps cuando estén disponibles y sean pertinentes.
- Mantén la arquitectura Expo y los componentes reutilizables. Cuida la identidad visual de UrbanPulse, la accesibilidad y la adaptación a distintos tamaños. Para cada revisión de interfaz, lee las reglas de accesibilidad y diseño incluidas en la skill local, sin descargarlas de la red. Aplica recomendaciones de React, Next.js o shadcn/ui solo si se usa la tecnología correspondiente.
- No inventes rutas, DTO, datos, estadísticas, roles, permisos ni estados. Respeta las restricciones de los dobles de prueba. Si falta una API, informa del bloqueo sin modificar el backend ni ampliar el encargo por tu cuenta.
- Para cambios funcionales o visuales, verifica los flujos afectados en la interfaz renderizada en móvil, tableta y escritorio. Incluye interacción real, accesibilidad, tipos, lint, pruebas y compilación según las instrucciones del proyecto.

## Entorno, pruebas y documentación

- Protege secretos y datos personales según [SECURITY.md](SECURITY.md). Usa plantillas y datos sintéticos. No sobrescribas configuraciones privadas ni expongas credenciales en comandos, registros o informes.
- Usa los [scripts de la raíz](scripts/README.md) en local y en CI. Mantén en `scripts/` los comandos públicos y separa los auxiliares internos por responsabilidad. Deja los derivados públicos de OpenAPI fuera de Git.
- Sigue la [guía del backend](backend/README.md) y los workflows de `.github/workflows/` para elegir comprobaciones según el alcance. Distingue las pruebas rápidas de los perfiles `postgres-it` e `integration`. Clasifica los nuevos IT y revisa los recuentos de Surefire y Failsafe. Las pruebas contra proveedores reales requieren consentimiento explícito y un entorno desechable.
- Ejecuta [k6](k6/README.md) y los ensayos con escritura en laboratorios aislados. Verifica proyecto, puertos, bases, montajes y destinos antes de usar credenciales de prueba. Retira solo recursos de pertenencia comprobada. Distingue el smoke de la medición de carga. Cada arranque de desarrollo renueva los tres volúmenes de datos.
- Actualiza las guías, el modelo, los [diagramas Mermaid](docs/diagrams/README.md), los ADR, las pruebas y `CHANGELOG.md` cuando corresponda. Usa una fuente `.mmd` por vista y deja los SVG locales fuera de Git. Conserva el contexto de las decisiones y las verificaciones históricas.

## Git y entrega

- Sigue el flujo de [contribución](CONTRIBUTING.md). Para una tarea nueva usa la base acordada de `main` y el prefijo adecuado entre `feature/`, `fix/`, `docs/`, `refactor/`, `test/` y `ci/`. Si el trabajo ya tiene rama, respétala.
- No prepares cambios en el índice, hagas commits, push, merge, PR ni despliegues sin solicitud. Cuando se pidan commits, usa Conventional Commits con tipo en inglés y descripción en castellano. Para una PR utiliza la [plantilla del repositorio](.github/pull_request_template.md).
- Respeta los límites de ejecución del encargo. Al cerrar, indica cambios, skills utilizadas, comprobaciones realizadas, resultados y limitaciones. Separa las pruebas superadas, fallidas y no ejecutadas. No atribuyas a la CI remota resultados locales ni presentes una comprobación anterior como evidencia del cambio actual.
