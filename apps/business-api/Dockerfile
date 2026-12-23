ARG MAVEN_IMAGE=maven:3.9.16-eclipse-temurin-21
ARG JAVA_IMAGE=eclipse-temurin:21-jre-jammy
FROM ${MAVEN_IMAGE} AS build
WORKDIR /build
COPY apps/business-api/ .
RUN --mount=type=cache,id=cskb-maven,target=/root/.m2,sharing=locked mvn -B -ntp package
FROM ${JAVA_IMAGE}
WORKDIR /app
RUN groupadd --system app && useradd --system --gid app --home /app app && mkdir -p /data/id-leases && chown -R app:app /data /app
COPY --from=build /build/kb-boot/target/kb-boot-*.jar /app/app.jar
COPY infra/deployment/java-entrypoint.sh /app/entrypoint.sh
USER app
EXPOSE 8080
ENTRYPOINT ["sh", "/app/entrypoint.sh"]
