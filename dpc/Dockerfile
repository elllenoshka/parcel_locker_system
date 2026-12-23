FROM maven:3.9-eclipse-temurin-21 AS build

WORKDIR /app

COPY pom.xml .
COPY src ./src

RUN mvn clean package -DskipTests

FROM eclipse-temurin:21-jre

WORKDIR /app

COPY --from=build /app/target/dpc-0.0.1-SNAPSHOT.jar app.jar
COPY analytics/fixtures /app/fixtures

EXPOSE 8000

ENTRYPOINT ["java", "-jar", "app.jar"]
