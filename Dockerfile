FROM eclipse-temurin:25-jdk AS build
WORKDIR /workspace
COPY gradlew gradlew.bat build.gradle settings.gradle gradle.properties ./
COPY gradle ./gradle
RUN chmod +x gradlew && ./gradlew --no-daemon --console=plain --version
COPY src ./src
RUN ./gradlew --no-daemon --console=plain quarkusBuild -x test

FROM eclipse-temurin:25-jre
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system api \
    && useradd --system --gid api --home-dir /app api
WORKDIR /app
COPY --from=build --chown=api:api /workspace/build/quarkus-app/ ./
USER api:api
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=5s --start-period=60s --retries=12 \
    CMD curl --fail --silent http://localhost:8080/health || exit 1
ENTRYPOINT ["java", "-jar", "/app/quarkus-run.jar"]
