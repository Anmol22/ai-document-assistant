# syntax=docker/dockerfile:1
# Multi-stage build (infrastructure-specification, ADR-009, ADR-010).
# Tests run in `mvnw verify` before any image is built, so the build stage skips them.

FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
# Normalise line endings in case the checkout converted them, then cache dependencies.
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw && ./mvnw -B -q dependency:go-offline
COPY src/ src/
RUN ./mvnw -B -q package -DskipTests

FROM eclipse-temurin:21-jre
# Non-root user (UID 10001). The shell is kept for connectivity debugging (ADR-010);
# a distroless runtime stage is the planned hardening follow-up.
RUN groupadd --system --gid 10001 app \
    && useradd --system --uid 10001 --gid app --no-create-home --shell /usr/sbin/nologin app
WORKDIR /app
COPY --from=build /workspace/target/doc-assistant-*.jar /app/app.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
