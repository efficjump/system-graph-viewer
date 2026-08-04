FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /build/backend
COPY backend/pom.xml .
RUN mvn -B -q dependency:go-offline
COPY backend/src src
COPY samples /build/samples
RUN mvn -B -q verify

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN apt-get update \
    && apt-get install -y --no-install-recommends git wget \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --system --uid 10001 --create-home appuser \
    && mkdir -p /var/lib/system-graph-viewer \
    && chown appuser:appuser /var/lib/system-graph-viewer
COPY --from=build /build/backend/target/system-graph-backend-*.jar app.jar
USER appuser
EXPOSE 8080
ENV SERVER_PORT=8080
HEALTHCHECK --interval=30s --timeout=3s --start-period=20s --retries=3 \
    CMD wget -q --spider http://127.0.0.1:8080/actuator/health || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
