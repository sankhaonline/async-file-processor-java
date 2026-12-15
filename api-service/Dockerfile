FROM maven:3.9-eclipse-temurin-25 AS build

WORKDIR /workspace

COPY . .

RUN mvn --batch-mode --no-transfer-progress -pl api-service -am package

FROM eclipse-temurin:25-jre

WORKDIR /app

RUN useradd --system --uid 10001 --create-home app

COPY --from=build --chown=app:app /workspace/api-service/target/api-service-1.0.0-SNAPSHOT.jar /app/app.jar

USER app

EXPOSE 8080

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-XX:+ExitOnOutOfMemoryError", "-jar", "/app/app.jar"]
