# Etapa 1: Compilación
FROM maven:3.9-eclipse-temurin-25 AS build

WORKDIR /app

COPY audit-service/pom.xml .

COPY audit-service/src ./src

COPY docs/events/examples /docs/events/examples

RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp package

# Etapa 2: Ejecución
FROM eclipse-temurin:25-jre-alpine

LABEL es.urbanpulse.audit.accepts="v2-catalog-changes"

RUN addgroup -S audit && adduser -S -G audit audit

WORKDIR /app

COPY --from=build /app/target/*.jar /app/audit.jar

USER audit

EXPOSE 8081

HEALTHCHECK --interval=15s --timeout=5s --start-period=45s --retries=5 CMD wget -q -O /dev/null "http://127.0.0.1:${PORT:-8081}/actuator/health/liveness" || exit 1

ENTRYPOINT ["java", "-jar", "/app/audit.jar"]
