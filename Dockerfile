# 1) React 화면 빌드
FROM node:22-alpine AS web
WORKDIR /web
COPY web/package.json web/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY web/ ./
RUN npm run build

# 2) Spring Boot 빌드 (화면은 static/ 으로 같이 들어간다)
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle build.gradle ./
COPY gradle gradle
RUN ./gradlew --no-daemon dependencies > /dev/null
COPY src src
COPY --from=web /web/dist web/dist
RUN ./gradlew --no-daemon bootJar -x test

# 영향도 분석용 git, 관련 테스트(process 모드)용 JDK 가 필요해서 JDK 이미지를 쓴다
FROM eclipse-temurin:21-jdk
RUN apt-get update && apt-get install -y --no-install-recommends git && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /src/build/libs/*.jar app.jar
COPY rulesets rulesets
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
