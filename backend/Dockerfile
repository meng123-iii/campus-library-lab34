FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY src ./src
RUN mvn -B -ntp package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /src/target/classes ./classes
COPY --from=build /src/target/dependencies ./lib
USER 10001:10001
EXPOSE 8080
CMD ["java", "-cp", "/app/classes:/app/lib/*", "library.ApiServer"]
