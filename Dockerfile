FROM eclipse-temurin:21-jdk AS build
WORKDIR /app

COPY gradlew gradlew
COPY gradle gradle
COPY build.gradle settings.gradle ./
COPY src src

RUN chmod +x gradlew && ./gradlew bootJar --no-daemon

FROM eclipse-temurin:21-jre
WORKDIR /app

RUN groupadd --system pingboard && useradd --system --gid pingboard --home /app pingboard \
    && mkdir -p /app/runtime /var/log/pingboard \
    && chown pingboard:pingboard /app/runtime /var/log/pingboard
COPY --from=build /app/build/libs/pingboard.jar app.jar
USER pingboard
ENV PINGBOARD_BIND=0.0.0.0

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
