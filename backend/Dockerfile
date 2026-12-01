FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY quotax-common quotax-common
COPY quotax-pojo quotax-pojo
COPY quotax-server quotax-server
RUN mvn -B package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/quotax-server/target/quotax-server.jar quotax.jar
USER 10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "quotax.jar"]
