# Exportación web con los tres orígenes públicos incorporados al bundle
FROM node:24-bookworm-slim AS build

WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci

COPY . .
ARG EXPO_PUBLIC_API_URL
ARG EXPO_PUBLIC_AUDIT_API_URL
ARG EXPO_PUBLIC_CONTEXT_API_URL

# Un origen se fija en la compilación. No imprimir una URL inválida en el registro de Docker.
RUN node -e 'for (const name of ["EXPO_PUBLIC_API_URL", "EXPO_PUBLIC_AUDIT_API_URL", "EXPO_PUBLIC_CONTEXT_API_URL"]) { \
    let u; try { u = new URL(process.env[name]) } catch {} \
    if (!u || u.protocol !== "https:" || u.username || u.password || u.search || u.hash || \
        !["/", "/api/v1", "/api/v1/"].includes(u.pathname) || /^(localhost\.?$|127\.|\[::1\]|0\.0\.0\.0$)/i.test(u.hostname)) \
      throw Error("Se requiere una URL HTTPS pública en " + name); \
    }'
RUN EXPO_NO_TELEMETRY=1 EXPO_NO_DOTENV=1 npx --no-install expo export --platform web --max-workers 2


# El contenedor final solo necesita Nginx y los recursos de la SPA
FROM nginx:stable-alpine AS runtime

COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist/ /usr/share/nginx/html/

EXPOSE 8888

CMD ["nginx", "-g", "daemon off;"]
