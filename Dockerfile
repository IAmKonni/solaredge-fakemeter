# ---- build stage ---------------------------------------------------------
FROM --platform=$BUILDPLATFORM maven:3.10.0-eclipse-temurin-27 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src src
ARG SKIP_TESTS=false
RUN mvn -B package -DskipTests=${SKIP_TESTS}

# ---- runtime stage -------------------------------------------------------
# glibc based image: jSerialComm ships native libraries for x86_64, armv7 and aarch64
FROM eclipse-temurin:21-jre

# non-root user; membership in "dialout" (gid 20 on Debian/Ubuntu/Raspberry Pi OS hosts)
# grants access to /dev/ttyUSB*
RUN groupadd --system fakemeter \
 && useradd --system --gid fakemeter --groups dialout --create-home --home-dir /home/fakemeter fakemeter

WORKDIR /app
COPY --from=build --chown=fakemeter:fakemeter /build/target/quarkus-app/lib/ /app/lib/
COPY --from=build --chown=fakemeter:fakemeter /build/target/quarkus-app/*.jar /app/
COPY --from=build --chown=fakemeter:fakemeter /build/target/quarkus-app/app/ /app/app/
COPY --from=build --chown=fakemeter:fakemeter /build/target/quarkus-app/quarkus/ /app/quarkus/
RUN mkdir -p /app/config && chown fakemeter:fakemeter /app/config

USER fakemeter
EXPOSE 8080
ENV JAVA_OPTS="-XX:+UseSerialGC -Xmx96m -XX:MaxRAMPercentage=50 -Djava.util.logging.manager=org.jboss.logmanager.LogManager"

HEALTHCHECK --interval=30s --timeout=5s --start-period=30s \
  CMD wget -qO- http://localhost:8080/q/health/live >/dev/null 2>&1 || exit 1

# Quarkus picks up /app/config/application.yaml (working directory) automatically
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/quarkus-run.jar"]
