FROM maven:3.9.5-eclipse-temurin-21 AS maven-base
WORKDIR /app
RUN mvn -version | grep -F 'Java version: 21' \
    && ldd --version 2>&1 | head -n 1 | grep -Eqi 'glibc|gnu libc'
COPY pom.xml .
RUN mvn dependency:go-offline
COPY src ./src

# The final image descends from this stage, so failure in either secure-filesystem
# suite prevents the Runner image from being produced.
FROM maven-base AS secure-filesystem-tests
RUN mvn -Dtest=SecureFilesystemCompatibilityVerifierTest,VerifiedBundleSnapshotterTest test

FROM secure-filesystem-tests AS builder
RUN mvn package

FROM eclipse-temurin:21-jdk
RUN apt-get update \
    && apt-get install -y --no-install-recommends docker.io \
    && rm -rf /var/lib/apt/lists/* \
    && docker --version
WORKDIR /app
COPY --from=builder /app/target/*.jar app.jar
COPY docker-entrypoint.sh /usr/local/bin/docker-entrypoint.sh
RUN chmod 0755 /usr/local/bin/docker-entrypoint.sh
EXPOSE 8090
ENTRYPOINT ["/usr/local/bin/docker-entrypoint.sh"]
