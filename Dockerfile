# ============================================================
# 苍穹外卖增强版 Dockerfile（多阶段构建）
# 阶段 1：Maven 编译打包；阶段 2：仅保留 JRE 与 jar，减小镜像体积
# ============================================================

# ---------- 构建阶段 ----------
FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /build

# 先复制 pom 并预下载依赖，充分利用 Docker 层缓存
COPY pom.xml .
RUN mvn -B -ntp dependency:go-offline

# 再复制源码构建（测试在 CI/本地执行，镜像构建跳过以加快速度）
COPY src ./src
RUN mvn -B -ntp -DskipTests package

# ---------- 运行阶段 ----------
FROM eclipse-temurin:17-jre-alpine
WORKDIR /app

# 非 root 用户运行，降低容器被攻破后的影响
RUN addgroup -S app && adduser -S app -G app \
    && mkdir -p /app/upload && chown -R app:app /app

COPY --from=build /build/target/*.jar /app/app.jar

ENV TZ=Asia/Shanghai \
    JAVA_OPTS="-XX:MaxRAMPercentage=75 -Duser.timezone=Asia/Shanghai"

USER app
EXPOSE 8080

# 用 sh -c 是为了让 JAVA_OPTS 支持运行时通过环境变量覆盖
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
