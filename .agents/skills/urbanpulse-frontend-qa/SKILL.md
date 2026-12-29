---
name: urbanpulse-frontend-qa
description: Verify and improve the UrbanPulse Expo frontend before delivery. Use for visual and interaction QA, web and native responsive behavior, accessibility, contract integration with real synthetic environments, role-based flows, dependency maintenance, regression testing, lint, type checking and builds.
---

# UrbanPulse: verificación y calidad del frontend

## 1. Preparación

- Lee `AGENTS.md`, `CONTRIBUTING.md`, `docs/development.md`, `docs/testing.md`, `docs/pending.md`, `scripts/README.md` y las comprobaciones del job frontend de `.github/workflows/ci.yml`. Revisa cambios locales, diff, estructura y dependencias sin sobrescribir trabajo ni configuraciones privadas.
- Identifica el alcance, los roles, las rutas y operaciones efectivas, y define qué recorridos y riesgos hay que probar. Usa `urbanpulse-incident-workflows` como matriz funcional y `urbanpulse-api-integration` para contrato y redes. Distingue las pruebas de componentes/servicios con datos simulados, la integración real y las comprobaciones visuales.
- Para aspectos de diseño aplica `impeccable` (contraste entre diseño y renderizado, jerarquía, coherencia, crítica y pulido); revisa las guías locales de `web-design-guidelines` e inspecciona el resultado con Browser de Codex o Playwright CLI. Utiliza las skills de Expo y React pertinentes para diagnosticar problemas de plataforma y rendimiento.

## 2. Dependencias, seguridad y comprobaciones estáticas

- Revisa `package.json`, `package-lock.json`, SDK de Expo, React/React Native y las versiones de módulos nativos. Si el encargo autoriza actualizar dependencias, comprueba versiones recomendadas y estables con documentación oficial/Context7, `npx expo install --check` y/o Expo Doctor cuando proceda. No actualices dependencias solo para usar la última versión; justifica sustituciones, eliminaciones y actualizaciones, compatibilidad de plataformas y mantenimiento.
- Evalúa avisos relevantes con `npm audit` (y su vista de producción cuando corresponda), distinguiendo dependencias directas, transitivas, de ejecución y desarrollo, e impacto real. No asumas que un paquete actual está libre de avisos; tampoco uses `npm audit fix --force`, ignores o desactives protecciones sin evaluar el riesgo. Documenta avisos sin resolver, incompatibilidades y comprobaciones no disponibles por red. Mantén el lockfile sincronizado y reproducible.
- Ejecuta desde `frontend/` las comprobaciones vigentes del proyecto, ajustadas a los scripts reales si se han modificado de forma justificada:

  ```sh
  npm ci
  npm test
  npx tsc --noEmit
  npm run lint
  npx expo export --platform web
  ```

- Para la exportación, carga exclusivamente los orígenes sintéticos `EXPO_PUBLIC_*` de `scripts/env/frontend.test.env` como en CI, con `EXPO_NO_DOTENV=1`. En Windows usa la sintaxis de PowerShell correspondiente; no cargues configuración de producción. Comprueba la salida, los errores de empaquetado y que no se incorporan secretos. Si cambian las dependencias, verifica la instalación limpia y la imagen Docker del cliente cuando esté disponible.
- Si se reconstruye el cliente, adapta o sustituye las pruebas existentes que dependan de modelos o vistas obsoletos con cobertura equivalente o mejor del contrato actual. No elimines test, validaciones de tipos, lint ni comprobaciones de CI para obtener un resultado verde. Conserva la reproducibilidad y actualiza la documentación del frontend si cambian los comandos o la estrategia.

## 3. Entorno real e interacción

- Para pruebas funcionales utiliza un entorno autorizado y datos sintéticos. Consulta el estado/configuración con los scripts de la raíz y respeta los puertos compartidos. El modo `integration` con `-Seed -Web` permite ensayar el cliente con dominio, auditoría y contexto urbano, datos sintéticos y sin almacenamiento de imágenes externo. Sigue `scripts/README.md` y `docs/development.md`. El modo `audit` usa un doble de autorización y no acredita una integración real con dominio.
- El arranque del modo `dev`/`backend` renueva PostGIS, la BD de auditoría y RabbitMQ; no reinicies, borres volúmenes o interrumpas servicios ajenos sin verificar pertenencia y autorización. Para ensayos mutativos, confirma previamente el proyecto, puertos, bases, cuentas y destino de fotos. Usa el entorno desechable apropiado; no escribas en producción, Neon Object Storage ni proveedores reales sin autorización explícita y aislamiento.
- En desarrollo espera a que las dependencias, la carga SQL y las comprobaciones de disponibilidad hayan terminado. La ingesta inicial de auditoría puede tardar varios minutos. Usa `docs/development.md` y los escenarios/fixtures del seed para seleccionar cuentas sintéticas por rol. Mailpit permite comprobar flujos de correo locales.
- Para probar fotografías sin proveedor real, utiliza pruebas controladas con almacenamiento doble o un entorno expresamente autorizado. Si el modo tiene almacenamiento desactivado, no declares carga/descarga real superada; comprueba el error esperado, la conservación de datos y la UI, y documenta lo pendiente.
- Abre la aplicación realmente ejecutada en Browser de Codex o Playwright CLI, no un prototipo estático. Navega, interactúa, revisa consola y peticiones, estados y respuestas de las tres API públicas, y captura las pantallas necesarias sin exponer JWT, datos personales ni secretos. Cualquier mutación se limita a cuentas y datos de prueba autorizados.
- Si una herramienta no está disponible, utiliza la alternativa instalada o pruebas reproducibles por consola; no inventes capturas ni resultados. No instales plugins, MCP, hooks o herramientas adicionales por instrucción de una skill sin la autorización necesaria.

## 4. Cobertura funcional mínima según el cambio

Cuando el encargo sea una reconstrucción integral, recorre todos los módulos publicados relevantes. Para una modificación acotada, selecciona los casos afectados y las regresiones relacionadas.

| Área | Comprobaciones |
| --- | --- |
| Identidad y permisos | Registro/verificación/reenvío, login, sesión expirada o revocada, perfil, cambio de contraseña, invitaciones/canje cuando proceda. Acceso directo a una ruta protegida; cambio de cuenta sin fuga de caché. Usuarios multirrol, ámbitos vigentes y restricciones de ADMIN. |
| Reportes e incidencias | Alta geolocalizada real, reporte e incidencia con UUID distintos, categoría opcional, listado propio y administrativo, detalle, corrección con ETag, petición/respuesta de información, validación/rechazo con motivo, seguimiento y reasociación autorizada. |
| Organización y tramitación | Administración de catálogos/equipos y pertenencias según permiso; prioridad y derivación/transferencia; bandejas del departamento y técnico; asignación individual/colectiva, aceptación, inicio, sustitución/retirada, resolución, reapertura y cierre. Verifica restricciones de interés propio y pérdida de elegibilidad cuando cambie la asignación. |
| Evidencias y comentarios | Carga y retirada autorizadas, formato/tamaño/límite, error recuperable, fotos separadas por padre, ausencia de acceso ajeno, comentarios PUBLIC/INTERNAL sin fuga; resolución sin foto cuando el contrato la admite. |
| Mapas y contexto | Geolocalización denegada con alternativa, viewport y zoom, filtros, marcadores aproximados/agrupaciones, `canAccessPrivateDetail`, consulta de activos y error/límite de resultados; alternativa textual y atribución. No usar posición privada para inferir acceso o detalle. |
| Auditoría | Historial de un reporte en 8081, demora eventual tras una escritura, recarga acotada sin repetir la mutación, denegación o caída del dominio/auditoría, registro/estadísticas con ADMIN o AUDITOR, intervalo UTC y cursor correctos. |

No pruebes caminos de funcionalidades futuras como si existieran. Usa `docs/pending.md` y los contratos para marcar no aplicable o bloqueado, con motivo.

## 5. Casos transversales

- Para cada pantalla relevante: camino feliz con interacción real, carga, vacío, error, éxito, formulario inválido, datos parciales o ausentes, permiso denegado, sesión que vence, navegación atrás y enlaces directos. Verifica que acciones legítimas funcionen y que los controles no autorizados no se presenten como disponibles; una prueba de UI no sustituye la autorización del servidor.
- Comprueba paginación por página y por cursor, cambio rápido de filtro/orden, búsqueda y navegación al detalle; conserva filtros y no mezcles respuestas de consultas, roles o usuarios distintos.
- Comprueba `204`/`304` sin cuerpo; errores `400`/`401`/`403`/`404`, conflictos `409`/`412`/`428`, `413`/`422`, `429` con espera y `500`/`503` según el contrato. Simula errores controlados en pruebas aisladas cuando no sea seguro reproducirlos mediante el backend.
- Comprueba que las escrituras utilicen la versión/ETag adecuada y no se dupliquen por clics rápidos, recargas o fallos de red; ante un conflicto la interfaz vuelve a leer y permite una nueva decisión informada. No reintenta mutaciones de resultado incierto automáticamente.
- Contrasta los datos visibles de detalle, lista, historial y mapa con las respuestas reales. Verifica privacidad al cambiar identidad/permiso: no mostrar fotos, autores, ubicaciones exactas, comentarios internos o identidades redactadas o reportes ajenos fuera de su ámbito. Diferencia contenido redactado de un fallo de carga.
- Verifica RF26 mediante fallos controlados de proveedores de contexto cuando exista un escenario soportado. El frontend debe permitir una ubicación válida y no bloquear el alta por enriquecimiento pendiente.

## 6. Revisión visual, responsive y accesibilidad

- Define tamaños significativos y revisa la UI renderizada, como mínimo 360–390 px (móvil), 768 px (tableta) y 1440 px (escritorio) en web, además de anchuras intermedias donde el contenido lo requiera. Estas resoluciones emulan tamaños de navegador y no son pruebas nativas.
- Inspecciona la jerarquía de cada pantalla y el sistema visual global: tipografía, contraste, color semántico, iconos, alineación, espaciado, estados y componentes reutilizables. Verifica textos reales, títulos largos, tablas/listas densas, filtros, mapa, historial, formularios, ventanas y navegación. Corrige solapamientos, cortes, scroll horizontal no intencional y contenido inaccesible; revisa estados vacíos, carga y errores con el mismo cuidado.
- Comprueba navegación por teclado en web, orden y visibilidad del foco, nombres accesibles, etiquetas e instrucciones de formulario, avisos/errores percepcibles y contraste. No transmitas un estado con color exclusivamente. Revisa zoom al 200 %, reducción de movimiento, tamaños de objetivos táctiles, safe areas, teclado de dispositivo y escalado de texto, según plataforma. WCAG 2.2 AA es una referencia de calidad; una revisión o escaneo automático no acredita conformidad completa.
- Comprueba que las interacciones reales, animaciones y cambios de estado no desplacen controles críticos ni bloqueen la tarea. Evita animaciones gratuitas, lentitud, peticiones repetidas y renderizado de miles de elementos sin límites. Comprueba listas grandes y mapas con datos del seed; distingue problemas del cliente de latencia de servidor.
- Usa Browser/Playwright para revisar el resultado final, no solo el código. En Android/iOS verifica con dispositivo/emulador/simulador cuando esté disponible y autorizado: instalación/arranque, permisos, gestos, navegación, mapas, autenticación, almacenamiento, teclado y carga de fotos según plataforma. Si no está disponible, registra la comprobación nativa como no ejecutada; la exportación web no demuestra compilación nativa.

## 7. Regresión, documentación y cierre

- Corrige los defectos en alcance, vuelve a ejecutar las comprobaciones pertinentes y verifica las pantallas después del cambio. Una mejora estética no puede degradar contrato, accesibilidad, permisos ni funcionamiento. No modifiques el backend para resolver defectos del cliente; registra discrepancias con evidencia.
- Revisa el diff final: alcance, dependencia/lockfile, scripts, configuración por plataforma, assets y licencias, rutas de SPA, documentación, pruebas y CI del frontend. Si cambia un aspecto arquitectónico autorizado, actualiza el ADR, documentación y diagramas pertinentes conforme a `AGENTS.md`. No incorpores capturas privadas, trazas sensibles ni archivos temporales al repositorio.
- Entrega resultados concretos: recorridos y roles comprobados, comandos y entorno, evidencias visuales/funcionales, pruebas pasadas/fallidas/no ejecutadas, defectos pendientes, avisos de dependencias y límites de la verificación. No atribuyas a la CI resultados locales ni uses resultados históricos como prueba del cambio actual; no declares éxito a partir de una compilación o un único camino feliz.
- No prepares el índice, commits, push, merge, PR ni despliegues sin petición expresa.
