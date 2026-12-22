# syntax=docker/dockerfile:1.7
# Imagen unica parametrizada por modulo: docker build --build-arg MODULE=triage-service .
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY triage-service/pom.xml triage-service/pom.xml
COPY assistant-service/pom.xml assistant-service/pom.xml
COPY alert-service/pom.xml alert-service/pom.xml
ARG MODULE
RUN --mount=type=cache,target=/root/.m2,sharing=locked ./mvnw -q -B -pl ${MODULE} -am dependency:go-offline
COPY . .
RUN --mount=type=cache,target=/root/.m2,sharing=locked ./mvnw -q -B -pl ${MODULE} -DskipTests -DskipITs package \
 && cp ${MODULE}/target/${MODULE}-*.jar /app.jar

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S app && adduser -S -G app -u 10001 app
WORKDIR /app
COPY --from=build /app.jar app.jar
USER 10001
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
