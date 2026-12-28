# Multi-stage Dockerfile for E-Marketplace Achat Microservice (Java 21 LTS)
FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /workspace

RUN apk add --no-cache maven
COPY pom.xml .
RUN mvn -B dependency:go-offline

COPY src ./src
RUN mvn -B clean package -DskipTests

FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app

RUN addgroup -S achat && adduser -S achat -G achat \
    && apk add --no-cache curl
COPY --from=builder /workspace/target/achat-service-*.jar /app/app.jar
RUN chown -R achat:achat /app

USER achat
EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=3 \
  CMD curl -fsS http://localhost:8080/actuator/health/liveness || exit 1

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
