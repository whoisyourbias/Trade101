# 저장소 루트에서 빌드한다: docker build -f backend/Dockerfile .
FROM eclipse-temurin:17-jdk-noble AS build
WORKDIR /src
COPY backend/gradlew backend/build.gradle.kts backend/settings.gradle.kts ./
COPY backend/gradle ./gradle
COPY backend/src/main ./src/main
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon bootJar

FROM eclipse-temurin:17-jre-noble
# deploy/staging/deploy.sh가 비밀값 파일의 소유자로 같은 UID를 쓴다.
RUN useradd --system --uid 10001 --no-create-home trade101
WORKDIR /app
COPY --from=build /src/build/libs/*-SNAPSHOT.jar app.jar
USER 10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
