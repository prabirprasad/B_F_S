FROM maven:3.9.11-eclipse-temurin-21 AS build
ARG MODULE
WORKDIR /src
COPY pom.xml .
COPY contracts contracts
COPY platform platform
COPY inventory-service inventory-service
COPY catalog-service catalog-service
COPY checkout-service checkout-service
COPY payment-mock payment-mock
COPY gateway gateway
COPY notification-worker notification-worker
COPY ai-ops ai-ops
COPY .mvn .mvn
COPY mvnw mvnw
RUN mvn -pl ${MODULE} -am -DskipTests package

FROM eclipse-temurin:21-jre
ARG MODULE
WORKDIR /app
COPY --from=build /src/${MODULE}/target/${MODULE}-0.1.0-SNAPSHOT.jar /app/app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
