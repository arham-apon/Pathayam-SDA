FROM maven:3.9-eclipse-temurin-21 AS builder
WORKDIR /app
COPY pom.xml .
RUN mvn -q -DskipTests dependency:go-offline
COPY src src
RUN mvn -q -DskipTests package
FROM eclipse-temurin:21-jre-alpine
# The compose healthcheck for this service is `curl -fsS /actuator/health`, and the
# alpine JRE image ships neither curl nor wget. Without this the container can never
# report healthy, and every service that waits on `condition: service_healthy`
# waits forever.
RUN apk add --no-cache curl
WORKDIR /app
COPY --from=builder /app/target/*.jar app.jar
EXPOSE 8085
ENTRYPOINT ["java","-jar","app.jar"]
