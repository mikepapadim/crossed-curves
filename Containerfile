# Without a GPU: the Vector API of Java on all cores.
#   docker build -t crossed-curves -f Containerfile .
#   docker run --rm -p 127.0.0.1:8109:8109 crossed-curves
FROM eclipse-temurin:25-jdk AS build
WORKDIR /app
COPY mvnw pom.xml ./
COPY .mvn .mvn
COPY src/main src/main
RUN ./mvnw -q -B package -Dmaven.test.skip=true

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /app/target/quarkus-app ./
COPY LICENSE NOTICE ./
USER 1000
ENV HOST=0.0.0.0 DEVICE=cpu
EXPOSE 8109
CMD ["java", "--enable-native-access=ALL-UNNAMED", "--add-modules=jdk.incubator.vector", "-jar", "quarkus-run.jar"]
