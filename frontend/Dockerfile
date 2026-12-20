# Etapa 1: exportar la aplicación Expo para web
FROM node:24-bookworm-slim AS build

WORKDIR /app

COPY package.json package-lock.json ./
RUN npm ci

COPY . .

ARG EXPO_PUBLIC_API_URL
ARG EXPO_PUBLIC_AUDIT_API_URL

RUN test -n "$EXPO_PUBLIC_API_URL" || \
    (echo "Falta EXPO_PUBLIC_API_URL" && exit 1)

ENV EXPO_PUBLIC_API_URL=${EXPO_PUBLIC_API_URL}

ENV EXPO_PUBLIC_AUDIT_API_URL=${EXPO_PUBLIC_AUDIT_API_URL}
# La imagen estática no puede cambiar de origen al arrancar nginx.
RUN node -e 'const u = new URL(process.env.EXPO_PUBLIC_AUDIT_API_URL); if (u.protocol !== "https:" || u.username || u.password || u.search || u.hash || !["/", "/api/v1", "/api/v1/"].includes(u.pathname) || /^(localhost\.?|127\.|\[::1\]|0\.0\.0\.0)/i.test(u.hostname)) throw Error("Se requiere una URL HTTPS pública de auditoría")'
RUN EXPO_NO_DOTENV=1 npx expo export --platform web


# Etapa 2: servir los recursos web
FROM nginx:stable-alpine AS runtime

COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist/ /usr/share/nginx/html/

EXPOSE 8888

CMD ["nginx", "-g", "daemon off;"]
