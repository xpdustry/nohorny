# syntax=docker/dockerfile:1@sha256:4edf897a3ffa55b89f906fc8cc78afdb3f1834cc9c7083565e611a8a7d5fe99e

FROM docker.io/eclipse-temurin:26-jdk@sha256:a45ef8c9f6304700665c5a5ac7250122e951831593bfa95859c295aea67f7d16 AS gradle

ENV GRADLE_HOME=/opt/gradle \
    GRADLE_USER_HOME=/cache/.gradle \
    GRADLE_OPTS="-Dorg.gradle.daemon=false -Dorg.gradle.parallel=true -Dorg.gradle.caching=true -Xmx2g"

COPY gradle/wrapper/gradle-wrapper.properties .

RUN apt-get update && apt-get install -y --no-install-recommends unzip wget \
    && GRADLE_VERSION=$(sed -nE 's/^distributionUrl=.*gradle-([0-9.]+)-(bin|all)\.zip/\1/p' gradle-wrapper.properties) \
    && echo "Using Gradle version: $GRADLE_VERSION" \
    && wget -q "https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip" \
    && unzip "gradle-$GRADLE_VERSION-bin.zip" -d /opt \
    && ln -s "/opt/gradle-$GRADLE_VERSION" /opt/gradle \
    && rm "gradle-$GRADLE_VERSION-bin.zip" \
    && apt-get remove -y unzip wget \
    && rm -rf /var/lib/apt/lists/*

ENV PATH="${GRADLE_HOME}/bin:${PATH}"

WORKDIR /app

COPY settings.gradle.kts build.gradle.kts ./
COPY gradle/libs.versions.toml gradle/
COPY build-logic/ build-logic/
COPY nohorny-common/build.gradle.kts nohorny-common/
COPY nohorny-plugin/build.gradle.kts nohorny-plugin/
COPY nohorny-frontend/build.gradle.kts nohorny-frontend/
COPY nohorny-server/build.gradle.kts nohorny-server/
COPY nohorny-server-standalone/build.gradle.kts nohorny-server-standalone/


FROM gradle AS build

ARG IS_RELEASE=false

ENV GRADLE_ARGS="-Pis_release=${IS_RELEASE}"

RUN --mount=type=cache,target=/cache/.gradle \
    gradle dependencies --no-daemon --stacktrace ${GRADLE_ARGS}

COPY nohorny-common/src/ nohorny-common/src/
COPY nohorny-server/src/ nohorny-server/src/
COPY nohorny-server-standalone/src/ nohorny-server-standalone/src/

RUN --mount=type=cache,target=/cache/.gradle \
    gradle :nohorny-server-standalone:shadowJar --no-daemon --stacktrace --build-cache ${GRADLE_ARGS}


FROM docker.io/eclipse-temurin:26-jre@sha256:0dbf52b3861a84e2a19c503245504e5a71a5f071ccb9c48997efd4a3454a52b7 AS runtime

RUN groupadd -g 1001 appgroup && \
    useradd -u 1001 -g appgroup -m -d /app -s /bin/false appuser && \
    install -d -o appuser -g appgroup -m 0755 /data

WORKDIR /app

COPY --from=build --chown=appuser:appgroup /app/nohorny-server-standalone/build/libs/nohorny-server-standalone.jar nohorny-server.jar

ENV JAVA_OPTS="-server \
    -XX:+UseContainerSupport \
    -XX:MaxRAMPercentage=75.0 \
    -XX:+UseG1GC \
    -Djava.security.egd=file:/dev/./urandom"

# The container has its own network, the published port decides what the host exposes
ENV NOHORNY_HTTP_HOST=0.0.0.0 \
    NOHORNY_DATA_DIRECTORY=/data

VOLUME ["/data"]

USER appuser

EXPOSE 8080

# exec makes Java the PID 1, otherwise the shell gets the SIGTERM of docker stop and never forwards it
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar nohorny-server.jar"]
