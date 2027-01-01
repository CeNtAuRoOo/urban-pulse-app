## Título

ADR-023. Swagger UI local para los tres contratos públicos

## Estado

Propuesto al equipo e implementado en la rama del panel. No modifica la distribución descrita en [ADR-008](ADR-008-frontend-spa-nginx.md).

## Fecha

2026-12-31

## Ámbito

Herramientas de API, desarrollo e integración local.

## Contexto

La referencia de ReDoc permite consultar el contrato. La entrega requiere además probar operaciones con credenciales del usuario y destinos verificables sin generar una segunda API.

## Opciones consideradas

La introspección de Spring duplicaría las fuentes modulares y no cubriría Python. Una CDN introduciría ejecución remota en una página que maneja tokens. Publicar la consola dentro de Nginx cambiaría la superficie expuesta y su política de seguridad.

## Decisión

Redocly resuelve los dos contratos Java públicos. FastAPI produce el JSON versionado que se coteja en CI. El comando [openapi](../../tools/openapi/README.md) sirve solo esos tres documentos, el selector y los recursos de `swagger-ui-dist` fijados en el lockfile. Un servidor Node opcional escucha en `127.0.0.1:8890` con lista cerrada de fichero, Host y método. La política de contenido restringe el destino a las API locales. No hay proxy, validador externo ni credenciales integradas. Cambiar la selección crea una instancia de Swagger UI sin la autorización anterior.

## Consecuencias

Cada API debe permitir expresamente el origen de la consola en su configuración local. Autenticación, autorización, límites y errores siguen en el servidor. El token introducido se usa en memoria y puede aparecer en las herramientas del navegador o el ejemplo curl. Se debe trabajar con datos sintéticos, cerrar la página y parar el proceso tras la prueba. El contrato interno se valida aparte. El despliegue no incluye el visor interactivo.
