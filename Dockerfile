# syntax=docker/dockerfile:1.7

FROM gradle:8.14.8-jdk21-noble@sha256:0e135e8bed414358490af1b62ebc251d9608e8824798e40118cbc47f0f3dc016 AS builder
WORKDIR /workspace

COPY build.gradle settings.gradle ./
COPY open-finance-domain/build.gradle open-finance-domain/
COPY open-finance-application/build.gradle open-finance-application/
COPY open-finance-infrastructure/build.gradle open-finance-infrastructure/
COPY acceptance-tests/build.gradle acceptance-tests/
COPY open-finance-domain/src open-finance-domain/src
COPY open-finance-application/src open-finance-application/src
COPY open-finance-infrastructure/src open-finance-infrastructure/src

RUN gradle --no-daemon :open-finance-infrastructure:bootJar -x test

FROM eclipse-temurin:21.0.13.1_2-jre-alpine-3.24@sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70 AS runtime
WORKDIR /app

RUN addgroup -S app && adduser -S -G app app
COPY --from=builder /workspace/open-finance-infrastructure/build/libs/open-finance-infrastructure-*-boot.jar /app/app.jar
COPY docker-entrypoint.sh /app/docker-entrypoint.sh
RUN chmod +x /app/docker-entrypoint.sh && chown -R app:app /app

USER app
ENV PORT=8080
STOPSIGNAL SIGTERM
EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=5 \
  CMD wget -qO- "http://127.0.0.1:${PORT}/actuator/health" | grep -q '"UP"' || exit 1

ENTRYPOINT ["/app/docker-entrypoint.sh"]
