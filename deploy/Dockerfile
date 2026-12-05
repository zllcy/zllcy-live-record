# 默认使用 Docker Hub；国内网络可传 --build-arg BASE_REGISTRY=docker.m.daocloud.io
ARG BASE_REGISTRY=docker.io

# ---------- 构建阶段 ----------
FROM ${BASE_REGISTRY}/library/maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build

# 先拷贝 pom，依赖未变化时可以复用缓存
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src
RUN mvn -B -q -DskipTests package

# ---------- 运行阶段 ----------
FROM ${BASE_REGISTRY}/library/eclipse-temurin:21-jre-jammy

LABEL org.opencontainers.image.title="zllcy-live-record" \
      org.opencontainers.image.description="Bilibili / Douyin live recording service" \
      org.opencontainers.image.version="1.0.0"

ENV TZ=Asia/Shanghai \
    LANG=C.UTF-8 \
    SERVER_PORT=6868 \
    DATA_FILE=/app/data/live-record.json \
    RECORD_DIR=/app/data/records \
    FFMPEG_PATH=/usr/bin/ffmpeg

# ffmpeg 用于录制与预览转封装；gosu 用于启动后以非 root 用户运行
RUN apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg tzdata curl gosu \
    && groupadd --gid 10001 app \
    && useradd --uid 10001 --gid app --home-dir /app --shell /usr/sbin/nologin --no-create-home app \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app
COPY --from=build /build/target/zllcy-live-record-1.0.0.jar /app/app.jar
COPY deploy/docker-entrypoint.sh /usr/local/bin/docker-entrypoint.sh
RUN chmod +x /usr/local/bin/docker-entrypoint.sh \
    && mkdir -p /app/data \
    && chown app:app /app/data

EXPOSE 6868
VOLUME ["/app/data"]

HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=3 \
    CMD curl -fsS "http://127.0.0.1:${SERVER_PORT}/api/system" >/dev/null || exit 1

ENTRYPOINT ["docker-entrypoint.sh"]
CMD ["java", "-jar", "/app/app.jar"]
