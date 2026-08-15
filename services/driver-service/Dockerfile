FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -B dependency:go-offline
COPY src ./src
RUN mvn -B clean package -DskipTests

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S pathayam && adduser -S pathayam -G pathayam
WORKDIR /app
COPY --from=build /build/target/driver-service.jar app.jar
USER pathayam
EXPOSE 8084
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
