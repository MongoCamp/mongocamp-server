# the jars of the server, the same for every platform
FROM --platform=$BUILDPLATFORM eclipse-temurin:25-jdk AS build
ARG COURSIER_VERSION="2.1.24"
RUN apt-get update && apt-get install -y --no-install-recommends curl ca-certificates git && rm -rf /var/lib/apt/lists/*
RUN curl -fsSL "https://github.com/coursier/coursier/releases/download/v${COURSIER_VERSION}/coursier" -o /usr/local/bin/cs && chmod +x /usr/local/bin/cs \
  && cs install --install-dir /usr/local/bin sbt
WORKDIR /build
COPY . .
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
RUN groupadd --system --gid 10001 mongocamp && useradd --system --uid 10001 --gid mongocamp --no-create-home --home-dir /opt/mongocamp mongocamp \
  && mkdir -p "$PLUGINS_DIRECTORY" && chown mongocamp:mongocamp /opt/mongocamp "$PLUGINS_DIRECTORY"
COPY --from=build /build/mongocamp-server/target/docker/jars /opt/mongocamp/jars
COPY --from=aot /opt/mongocamp/server.aot /opt/mongocamp/server.aot
COPY --chmod=755 docker/start.sh /opt/mongocamp/start.sh
WORKDIR /opt/mongocamp
USER mongocamp
EXPOSE 8080
ENTRYPOINT ["/opt/mongocamp/start.sh"]
