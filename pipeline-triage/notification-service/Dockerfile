# syntax=docker/dockerfile:1
# Build from the repository root: docker build -f notification-service/Dockerfile -t triage/notification-service:local .

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
# The reactor reads every module POM, even for modules that are not built.
COPY pom.xml ./
COPY triage-common/pom.xml triage-common/
COPY ingestion-service/pom.xml ingestion-service/
COPY incident-service/pom.xml incident-service/
COPY diagnosis-service/pom.xml diagnosis-service/
COPY remediation-service/pom.xml remediation-service/
COPY notification-service/pom.xml notification-service/
COPY api-gateway/pom.xml api-gateway/
COPY bff/pom.xml bff/
COPY triage-common/src/main triage-common/src/main
COPY notification-service/src/main notification-service/src/main
# One Maven cache shared by all six images; "locked" stops parallel builds from writing to it at the same time.
RUN --mount=type=cache,id=triage-m2,target=/root/.m2,sharing=locked \
    mvn -B -ntp -pl notification-service -am -DskipTests package \
    && cp notification-service/target/notification-service-*.jar /workspace/app.jar

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S -g 10001 triage && adduser -S -D -H -u 10001 -G triage triage \
    && mkdir -p /var/log/triage/audit && chown 10001:10001 /var/log/triage/audit && chmod 750 /var/log/triage/audit
WORKDIR /app
COPY --from=build /workspace/app.jar app.jar
USER 10001:10001
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
LABEL org.opencontainers.image.title="notification-service" \
      org.opencontainers.image.description="Pipeline Failure Triage Platform: notification-service" \
      org.opencontainers.image.vendor="pipeline-triage"
# Port 8085. Runs with a read-only root file system (writable: /tmp).
EXPOSE 8085
HEALTHCHECK --interval=10s --timeout=5s --start-period=180s --retries=6 \
    CMD wget -q -O /dev/null http://127.0.0.1:8085/actuator/health || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
