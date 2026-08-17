FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
# Every module the root pom lists must be present for Maven to parse the
# aggregator, even when building a single one with -pl. .dockerignore keeps
# target/ and the Python service out of the context.
COPY services services
RUN mvn -q -pl services/notification-service -am clean package -DskipTests

FROM eclipse-temurin:21-jre-alpine
# The compose healthcheck for this service is `curl -fsS /actuator/health`, and the
# alpine JRE image ships neither curl nor wget. Without this the container can never
# report healthy, and every service that waits on `condition: service_healthy`
# waits forever.
RUN apk add --no-cache curl
WORKDIR /app
COPY --from=build /app/services/notification-service/target/notification-service-*.jar app.jar
EXPOSE 8082
ENTRYPOINT ["java", "-jar", "app.jar"]
