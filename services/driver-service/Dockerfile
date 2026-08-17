FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -B dependency:go-offline
COPY src ./src
RUN mvn -B clean package -DskipTests

FROM eclipse-temurin:21-jre-alpine
# The compose healthcheck for this service is `curl -fsS /actuator/health`, and the
# alpine JRE image ships neither curl nor wget. Without this the container can never
# report healthy, and every service that waits on `condition: service_healthy`
# waits forever.
RUN apk add --no-cache curl
RUN addgroup -S pathayam && adduser -S pathayam -G pathayam
WORKDIR /app
COPY --from=build /build/target/driver-service.jar app.jar
USER pathayam
EXPOSE 8084
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
