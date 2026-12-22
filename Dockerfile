# syntax=docker/dockerfile:1

FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder
WORKDIR /build

# Copy reactor POMs first to cache Maven dependency resolution across source changes
COPY pom.xml ./
COPY common/pom.xml common/pom.xml
COPY auth/pom.xml auth/pom.xml
COPY claims/pom.xml claims/pom.xml
COPY documents/pom.xml documents/pom.xml
COPY notifications/pom.xml notifications/pom.xml
COPY workflow/pom.xml workflow/pom.xml
COPY api-app/pom.xml api-app/pom.xml

RUN mvn -B -pl api-app -am dependency:go-offline || true

# Copy module sources and package the thin runnable Spring Boot fat JAR
COPY common/src common/src
COPY auth/src auth/src
COPY claims/src claims/src
COPY documents/src documents/src
COPY notifications/src notifications/src
COPY workflow/src workflow/src
COPY api-app/src api-app/src

RUN mvn -B -pl api-app -am clean package -DskipTests


FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app

# Create non-root runtime user and optional local document directory
RUN addgroup -S appgroup \
    && adduser -S appuser -G appgroup \
    && mkdir -p /app/data/claim-documents \
    && chown -R appuser:appgroup /app

COPY --from=builder --chown=appuser:appgroup /build/api-app/target/api-app-0.0.1-SNAPSHOT.jar /app/app.jar

USER appuser

ENV SPRING_PROFILES_ACTIVE=prod
EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
  CMD wget --no-verbose --tries=1 --spider "http://127.0.0.1:${PORT:-8080}/actuator/health" || exit 1

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-XX:+ExitOnOutOfMemoryError", "-Djava.security.egd=file:/dev/urandom", "-jar", "/app/app.jar"]
