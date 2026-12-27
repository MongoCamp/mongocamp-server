# the jars of the server, the same for every platform
FROM --platform=$BUILDPLATFORM eclipse-temurin:25-jdk AS build
ARG COURSIER_VERSION="2.1.27"
# of the file "coursier" in the release, change it together with the version
ARG COURSIER_SHA256="3ca246c74dd46225cc9c1e708a06a50529aa0b554cd5bff93324bf5e6fe065a6"
RUN apt-get update && apt-get install -y --no-install-recommends curl ca-certificates git && rm -rf /var/lib/apt/lists/*
# GitHub answers now and then with 503
RUN curl -fsSL --retry 5 --retry-all-errors "https://github.com/coursier/coursier/releases/download/v${COURSIER_VERSION}/coursier" -o /usr/local/bin/cs && echo "${COURSIER_SHA256}  /usr/local/bin/cs" | sha256sum -c - && chmod +x /usr/local/bin/cs \
  && { for wait in 5 15 30 60 0; do cs install --install-dir /usr/local/bin sbt && exit 0; sleep $wait; done; exit 1; }
WORKDIR /build
COPY . .
# Maven Central ends downloads now and then or refuses them with 429
RUN for wait in 15 30 60 0; do sbt --server --batch -Dsbt.server.autostart=false 'mongocamp-server/update' && exit 0; sleep $wait; done; exit 1
RUN sbt --server --batch -Dsbt.server.autostart=false 'mongocamp-server/stageJars'

FROM eclipse-temurin:25-jre AS jre

# the AOT cache only works with the same JVM and the same paths of the jars as in the image
FROM mongocamp/mongodb:9.0 AS aot
USER root
RUN command -v curl > /dev/null || { apt-get update && apt-get install -y --no-install-recommends curl; }
COPY --from=jre /opt/java/openjdk /opt/java/openjdk
ENV PATH="/opt/java/openjdk/bin:$PATH"
COPY --from=build /build/mongocamp-server/target/docker/jars /opt/mongocamp/jars
COPY docker/train-aot.sh /train-aot.sh
RUN bash /train-aot.sh

FROM jre
ENV PLUGINS_DIRECTORY="/opt/mongocamp/plugins"
# the security updates since the base image was built. The server does not use pebble, the service manager of the base image
RUN apt-get update && apt-get upgrade -y && rm -rf /var/lib/apt/lists/* /usr/bin/pebble
RUN groupadd --system --gid 10001 mongocamp && useradd --system --uid 10001 --gid mongocamp --no-create-home --home-dir /opt/mongocamp mongocamp \
  && mkdir -p "$PLUGINS_DIRECTORY" && chown mongocamp:mongocamp /opt/mongocamp "$PLUGINS_DIRECTORY"
COPY --from=build /build/mongocamp-server/target/docker/jars /opt/mongocamp/jars
COPY --from=aot /opt/mongocamp/server.aot /opt/mongocamp/server.aot
COPY --chmod=755 docker/start.sh docker/healthcheck.sh /opt/mongocamp/
WORKDIR /opt/mongocamp
USER mongocamp
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=6s --start-period=60s CMD ["/opt/mongocamp/healthcheck.sh"]
ENTRYPOINT ["/opt/mongocamp/start.sh"]
