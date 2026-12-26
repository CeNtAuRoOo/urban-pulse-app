# ---------- Build stage ----------
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /build

# Copiamos primero el pom para aprovechar la caché de dependencias
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

# Copiamos el código y compilamos
COPY src ./src
RUN mvn -B -q clean package -DskipTests

# ---------- Runtime stage ----------
FROM eclipse-temurin:25-jre AS runtime
WORKDIR /app

# Copiamos el jar generado
COPY --from=build /build/target/urban-context-*.jar app.jar

EXPOSE 8082 9090

ENTRYPOINT ["java", "-jar", "/app/app.jar"]