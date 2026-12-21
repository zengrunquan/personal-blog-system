# syntax=docker/dockerfile:1

# ================================================
# 阶段 1：Maven 构建 SpringBoot 可执行 JAR（Java 11 字节码目标）
# ================================================
FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder
WORKDIR /build

COPY pom.xml ./
RUN mvn dependency:go-offline -B

COPY src ./src
RUN mvn clean package -DskipTests -B

# ================================================
# 阶段 2：轻量级 JRE 运行时镜像
# ================================================
FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app

ENV TZ=Asia/Shanghai \
    SERVER_PORT=8080 \
    SPRING_PROFILES_ACTIVE=prod \
    BLOG_UPLOAD_DIR=/app/uploads \
    BLOG_MEDIA_CLEANUP_ENABLED=false

# 提前准备持久化上传根目录，默认关闭后台清理器防止误删数据
RUN mkdir -p /app/uploads/image /app/uploads/file

COPY --from=builder /build/target/personal-blog-backend.jar /app/app.jar

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=45s --retries=3 \
    CMD wget -qO- http://127.0.0.1:8080/api/auth/session >/dev/null 2>&1 || exit 1

ENTRYPOINT ["java", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "-jar", "/app/app.jar"]
