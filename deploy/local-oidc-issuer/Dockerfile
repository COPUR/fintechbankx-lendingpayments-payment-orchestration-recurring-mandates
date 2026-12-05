# syntax=docker/dockerfile:1.7

FROM gradle:8.14.8-jdk21-noble@sha256:0e135e8bed414358490af1b62ebc251d9608e8824798e40118cbc47f0f3dc016 AS builder
WORKDIR /build
COPY LocalOidcIssuer.java .
RUN javac -d /out LocalOidcIssuer.java

FROM eclipse-temurin:21.0.13.1_2-jre-alpine-3.24@sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70 AS runtime
WORKDIR /app
RUN addgroup -S oidc && adduser -S -G oidc oidc
COPY --from=builder /out /app
RUN chown -R oidc:oidc /app
USER oidc
ENV OIDC_PORT=8090
EXPOSE 8090
HEALTHCHECK --interval=10s --timeout=3s --start-period=10s --retries=5 \
  CMD wget -qO- "http://127.0.0.1:${OIDC_PORT}/health" | grep -q '"UP"' || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-cp", "/app", "LocalOidcIssuer"]
