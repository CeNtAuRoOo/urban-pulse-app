## Título

ADR-008: Exportación web SPA y contenedor Nginx independiente

## Estado

Aceptado (estrategia), validación de imagen de producción pendiente en la fecha de la decisión.

El 24 y el 25/12/2026 se comprobó [la imagen en local](../testing.md#verificación-local-de-diciembre-de-2026) con orígenes HTTPS de prueba, enlaces directos y recargas en el navegador. Sigue pendiente la validación del [entorno de destino](../pending.md#o01).

## Fecha

2026-10-13

## Ámbito

Distribución web del frontend UrbanPulse

## Contexto

UrbanPulse comparte una base de código Expo/React Native para navegadores y dispositivos móviles (ADR-003). La aplicación será principalmente interactiva y consumirá la API REST independiente de Spring Boot. El repositorio utiliza Docker Compose solo en desarrollo; en producción se desea desplegar la web y el backend por separado, sin asumir la necesidad de renderizado del lado del servidor.

## Opciones consideradas

1. **Exportación SPA estática y servidor web ligero** (Nginx): no requiere un proceso Node.js permanente para servir la web.
2. Expo Web con renderizado de servidor (_server output_): capacidad adicional que no se necesita en la etapa inicial y complica hosting.
3. Exportación estática prerenderizada (_static output_): útil para páginas públicas con contenido prerenderizable, menos relevante para la interacción autenticada prevista.
4. Servir el frontend desde Spring Boot: simplifica el número de servicios desplegados, pero impide la separación operativa elegida.

## Decisión

Configurar `frontend/app.json` con `web.output="single"`. Utilizar Metro/Expo para exportar `dist/` mediante `npx expo export --platform web`. Servirlo mediante un **contenedor Nginx independiente** utilizando `frontend/Dockerfile` multietapa y `frontend/nginx.conf` con fallback a `index.html` para las rutas de Expo Router. Mantener `frontend/Dockerfile.dev` con Expo Dev Server para el desarrollo y `compose.yaml` solo en local.

La compilación de Expo incorpora los tres orígenes públicos, `EXPO_PUBLIC_API_URL` para el dominio municipal, `EXPO_PUBLIC_AUDIT_API_URL` para auditoría y `EXPO_PUBLIC_CONTEXT_API_URL` para [contexto urbano](ADR-020-contexto-urbano-microservicio.md). Estas variables son visibles en el navegador. Si cambia un origen hay que reconstruir la imagen.

## Consecuencias

**Ventajas:** despliegue web independiente, imagen final pequeña, sin Node.js en ejecución en producción, navegación SPA y proceso de compilación reproducible mediante npm/lockfile.

**Costes y riesgos:** configuración pública ligada a la compilación, gestión de HTTPS/CORS, rutas SPA en Nginx, posible necesidad futura de SSR/prerenderizado y diferenciación entre la distribución web Docker y las aplicaciones móviles nativas.

[Referencia relacionada](../deployment.md).
