FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle build.gradle ./
COPY gradle gradle
RUN ./gradlew --no-daemon dependencies > /dev/null
COPY src src
RUN ./gradlew --no-daemon bootJar -x test

# 영향도 분석용 git, 관련 테스트(process 모드)용 JDK 가 필요해서 JDK 이미지를 쓴다
FROM eclipse-temurin:21-jdk
RUN apt-get update && apt-get install -y --no-install-recommends git && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /src/build/libs/*.jar app.jar
COPY rulesets rulesets
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
