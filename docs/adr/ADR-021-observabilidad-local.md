## Título

ADR-021. Observabilidad local de los servicios y del laboratorio k6

## Estado

Aceptado por el equipo según la confirmación del 31/12/2026. Integrado en main desde `feature/observabilidad`. La [evidencia de pruebas](../testing.md#observabilidad-y-rendimiento) recoge el alcance de la verificación local.

## Fecha

30/12/2026.

## Ámbito

Dominio, auditoría, API de contexto urbano, ingesta, Compose y [k6](../../k6/README.md). Mantiene las decisiones sobre [auditoría](ADR-019-auditoria-integrada.md) y [contexto](ADR-020-contexto-urbano-microservicio.md).

## Contexto

Una subida de latencia percibida por k6 puede deberse al dominio, a la autorización de una lectura o a una consulta local. Los percentiles del cliente por sí solos tampoco explican si un hecho llegó a auditoría. El catálogo y el tiempo tienen ciclos de actualización independientes. Necesitamos observar tiempos, fallos y recuperación por etapa, conservar los ensayos comparables y poder trabajar sin infraestructura de monitorización.

Los servicios comparten una máquina de desarrollo, manejan información privada y exponen las API a clientes sin privilegios operativos. La identidad técnica de recogida necesita permisos propios. Los identificadores de petición, recurso, evento y turno de ingesta tienen significados y tiempos de vida distintos.

## Opciones consideradas

- Los registros de consola y los informes k6 ya permiten investigar una operación concreta. Calcular tasas y distribuciones de los cuatro procesos a partir de texto exigiría tratar cada registro y conservar datos con más detalle del necesario.
- Spring Boot integra Micrometer y admite JSON con el formato Logstash. En Python, el cliente oficial de Prometheus y un formateador de `logging` cubren la misma necesidad sin cambiar el servidor ASGI. Prometheus consulta cada proceso y Grafana presenta las series locales.
- Loki y Alloy exigirían recogida, almacenamiento, control de acceso y borrado de registros. El volumen local y el diagnóstico por Docker permiten posponerlos. El trazado distribuido completo requiere propagar y muestrear trazas. Para estos recorridos bastan la correlación HTTP y los UUID ya definidos en los eventos.
- Un Pushgateway conservaría muestras del proceso efímero, con riesgo de confundir el último envío con un proceso vivo. La tabla de turnos y los metadatos de publicación ya conservan el resultado que interesa.

## Decisión

1. Emitir una línea JSON por registro a la consola. INFO es el nivel habitual y DEBUG aumenta el detalle del código propio. Se excluyen secretos, texto de proveedores, parámetros, cuerpos y trazas sin sanear. El cliente no elige el `requestId`. El dominio solo acepta la correlación remitida por un servicio interno después de autenticar el canal.
2. Aprovechar el registro Prometheus de Micrometer y la instrumentación automática de HTTP, JVM, HikariCP y RabbitMQ. Medir aparte las fases que HTTP no separa. En Python, medir HTTP por plantilla de FastAPI, operaciones, descargas y ejecución del programador. Registrar duraciones en segundos y mantener etiquetas de catálogo cerrado.
3. Activar [Prometheus y Grafana](../../compose.observability.yaml) mediante `-Observability`. Los servicios mantienen sus sondas y funcionan sin los visores. El script genera una credencial efímera exclusiva de recogida. Las interfaces de consulta se vinculan a loopback. Cada proyecto conserva sus volúmenes de series y configuración local de Grafana. El programador expone su propio objetivo interno. `once` termina sin abrir un puerto.
4. En el laboratorio de carga, reservar puertos y volúmenes nuevos por sesión, verificar el proyecto antes de utilizar credenciales y habilitar Remote Write solo allí. Comparar el recuento nominal exportado con el JSON de k6. Conservar los informes y un resumen de servidor. Retirar los recursos verificados al cerrar.
5. Conservar la auditoría funcional y la conciliación por UUID y contenido. Una confirmación del broker, el cambio de estado en Outbox y una inserción en auditoría son tres observaciones distintas.

## Consecuencias

Los [indicadores](../observability.md) permiten comparar rutas y localizar degradaciones sin añadir llamadas remotas al flujo de negocio. La [vista operativa](../diagrams/sistema-observabilidad.mmd) distingue las redes y las fuentes de datos. El coste incluye memoria por serie, histogramas selectivos, muestras periódicas de estado y dos contenedores opcionales. Se mantiene una instancia por proceso de Python. Un cambio a varios workers requerirá revisar la agregación.

Los contadores se reinician con el proceso. Las muestras pueden perder un pico breve, los cuantiles del servidor son estimaciones y el laboratorio se elimina. El receptor de k6 tiene un horizonte de compatibilidad que hay que revisar antes de cambiar de versión. Las [condiciones de despliegue](../deployment.md) y los [pendientes](../pending.md) incluyen aislamiento del entorno destino, retención, objetivos y nuevas mediciones cuando se complete la arquitectura.
