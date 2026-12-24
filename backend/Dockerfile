FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app

# G09: 构建上下文改为仓库根。聚合 POM 先安装 reader-engine 的两个本地 jar，
# 再按 reactor 顺序编译 reader-engine -> backend。
COPY pom.xml ./pom.xml
COPY reader-engine/pom.xml ./reader-engine/pom.xml
COPY backend/pom.xml ./backend/pom.xml
COPY reader-engine/src ./reader-engine/src
COPY backend/src ./backend/src

RUN mvn -B clean package -DskipTests -pl backend -am

FROM eclipse-temurin:17-jre-alpine
WORKDIR /app

RUN apk add --no-cache curl

COPY --from=build /app/backend/target/*.jar app.jar

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]
