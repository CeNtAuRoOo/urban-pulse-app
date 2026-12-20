# Etapa 1: Compilación
FROM maven:3.9.16-eclipse-temurin-25 AS build

WORKDIR /app

COPY pom.xml .

RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -ntp dependency:go-offline

COPY src ./src

RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -ntp package


# Etapa 2: Ejecución
FROM eclipse-temurin:25-jre AS runtime
LABEL es.urbanpulse.audit.requires="v2-catalog-changes"

WORKDIR /app

COPY --from=build /app/target/*.jar /app/app.jar

RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
HEALTHCHECK --interval=10s --timeout=6s --start-period=60s --retries=3 CMD ["curl", "-fsS", "--max-time", "5", "http://127.0.0.1:8080/actuator/health/readiness"]

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]

