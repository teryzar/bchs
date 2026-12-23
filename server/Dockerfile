FROM maven:3-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src src
RUN mvn -B -q package -DskipTests

FROM eclipse-temurin:21-jre
COPY --from=build /src/target/bchs-server.jar /app/bchs-server.jar
ENTRYPOINT ["java", "-jar", "/app/bchs-server.jar"]
