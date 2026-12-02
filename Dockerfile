FROM maven:3.9.16-eclipse-temurin-21@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS source
WORKDIR /workspace
COPY pom.xml .
COPY gateway gateway
COPY services services
COPY stubs stubs
COPY docker/health/HealthProbe.java /probe/
RUN javac -d /probe /probe/HealthProbe.java

FROM source AS build
ARG MODULE
RUN --mount=type=cache,id=prop-maven-repository,target=/root/.m2/repository,sharing=locked \
    --mount=type=secret,id=maven_truststore \
    if [ -f /run/secrets/maven_truststore ]; then \
        export MAVEN_OPTS="${MAVEN_OPTS:-} -Djavax.net.ssl.trustStore=/run/secrets/maven_truststore"; \
    fi && \
    mvn -B -ntp -pl "$MODULE" -am -DskipTests package && \
    mkdir /artifact && cp "$MODULE"/target/*-SNAPSHOT.jar /artifact/app.jar

FROM eclipse-temurin:21-jre@sha256:6685f53f44eb3e4878625c6995e05384066e9d400df2eb18fcc7888740492ec7
WORKDIR /app
COPY --from=build /artifact/app.jar /app/app.jar
COPY --from=source /probe/HealthProbe.class /app/HealthProbe.class
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-Xmx256m", "-jar", "/app/app.jar"]
