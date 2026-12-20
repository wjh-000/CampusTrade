FROM node:22-alpine AS ui
WORKDIR /web
COPY web/package*.json ./
RUN npm ci --no-audit --no-fund
COPY web/ ./
RUN npm run build

FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml ./
COPY src/ src/
COPY --from=ui /web/dist web/dist
# Preserve downloaded artifacts across builds. Only retry Central transfer errors.
RUN --mount=type=cache,target=/root/.m2/repository,sharing=locked <<'BUILD'
set -eu
if mvn -B -ntp package > /tmp/maven.log 2>&1; then
    cat /tmp/maven.log
else
    cat /tmp/maven.log
    grep -Eq 'Could not transfer .*from/to central .*(429|50[0234]|timed out|Connection reset)' /tmp/maven.log || exit 1
    echo 'Retrying Maven Central via Google mirror'
    cat > /tmp/mirror.xml <<'XML'
<settings>
  <mirrors>
    <mirror>
      <id>google-central</id>
      <mirrorOf>central</mirrorOf>
      <url>https://maven-central.storage-download.googleapis.com/maven2/</url>
    </mirror>
  </mirrors>
</settings>
XML
    mvn -B -ntp -U -s /tmp/mirror.xml package
fi
BUILD

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/target/campus-trade.jar app.jar
# 让探针可以直接运行，不必每次解压可执行 JAR 或启动 Spring。
COPY --from=build /app/target/classes/cn/campustrade/ops/ReadinessProbe.class /app/probe/cn/campustrade/ops/ReadinessProbe.class
USER 10001
ENV SPRING_PROFILES_ACTIVE=mysql SERVER_ADDRESS=0.0.0.0
EXPOSE 18081
ENTRYPOINT ["java","-jar","app.jar"]
