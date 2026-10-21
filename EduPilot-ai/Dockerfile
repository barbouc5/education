# syntax=docker/dockerfile:1

FROM maven:3.9.5-eclipse-temurin-21-alpine AS builder

WORKDIR /app

COPY pom.xml .

RUN --mount=type=cache,target=/root/.m2 \
    mvn dependency:go-offline

COPY src ./src

RUN --mount=type=cache,target=/root/.m2 \
    mvn clean package -DskipTests

FROM eclipse-temurin:21-alpine

WORKDIR /app

# Read-only provenance checked with `docker image inspect`; it does not alter
# the application, database, Robot catalogue, or runtime behaviour.
LABEL org.opencontainers.image.version="6.1.2" \
      org.opencontainers.image.title="edupilot-ai"

COPY --from=builder /app/target/*.jar app.jar

EXPOSE 8082

ENTRYPOINT ["java", "-jar", "app.jar"]
