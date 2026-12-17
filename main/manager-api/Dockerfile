# 在构建器本机编译字节码，运行阶段使用发布目标架构。
ARG RUNTIME_BASE=dependencies
FROM --platform=$BUILDPLATFORM maven:3.9-eclipse-temurin-21-alpine AS builder
WORKDIR /build

# 注入 CCR MITM 代理的 CA 证书（Docker Desktop VM 网络可能仍经过 CCR）
RUN --mount=type=secret,id=ccr-ca,dst=/tmp/ccr-ca.pem \
    if [ -s /tmp/ccr-ca.pem ]; then \
      cp /tmp/ccr-ca.pem /usr/local/share/ca-certificates/ccr-ca.crt && \
      update-ca-certificates && \
      keytool -importcert -alias ccr-ca -file /tmp/ccr-ca.pem \
        -keystore "$JAVA_HOME/lib/security/cacerts" \
        -storepass changeit -noprompt; \
    fi

COPY pom.xml .
COPY src/main ./src/main
# 使用独立 Maven 缓存，只解析打包所需依赖，跳过测试编译。
RUN --mount=type=cache,id=manager-api-m2,target=/root/.m2/repository,sharing=locked \
    mvn -B -ntp -Dmaven.test.skip=true package
RUN mv target/xiaozhi-esp32-api.jar app.jar \
    && java -Djarmode=tools -jar app.jar extract --layers --destination /layers

FROM eclipse-temurin:21-jre-alpine AS dependencies
WORKDIR /app
RUN addgroup -S app -g 1001 && adduser -S app -u 1001 -G app

# 仅稳定依赖和 Spring Boot 加载器进入 ACR 依赖镜像。
COPY --link --from=builder --chown=1001:1001 /layers/dependencies/ /app/
COPY --link --from=builder --chown=1001:1001 /layers/spring-boot-loader/ /app/

FROM ${RUNTIME_BASE} AS runner
COPY --link --from=builder --chown=1001:1001 /layers/snapshot-dependencies/ /app/
COPY --link --from=builder --chown=1001:1001 /layers/application/ /app/

USER app

ENV TZ=Asia/Shanghai \
    JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -Djava.security.egd=file:/dev/./urandom" \
    SPRING_PROFILES_ACTIVE=prod

EXPOSE 8002

HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
  CMD wget --no-verbose --tries=1 --spider http://127.0.0.1:8002/xiaozhi/actuator/health || exit 1

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
