# ./kotlin downloads the Kotlin Toolchain and a JDK by itself.
FROM buildpack-deps:noble-curl AS build
WORKDIR /src
COPY kotlin module.yaml ./
COPY resources resources
COPY src src
# The cache keeps those and the dependencies between builds.
RUN --mount=type=cache,target=/root/.cache \
    ./kotlin package --format=executable-jar \
    && cp build/tasks/_*_executableJarJvm/*-jvm-executable.jar /homer.jar

FROM eclipse-temurin:25-jre
RUN useradd --system homer
USER homer
WORKDIR /app
COPY --from=build /homer.jar homer.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "homer.jar"]
