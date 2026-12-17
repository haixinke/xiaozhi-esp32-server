# 采用与 CI 一致的 Node 版本，使用构建器本机架构编译静态文件。
ARG RUNTIME_BASE=dependencies
FROM --platform=$BUILDPLATFORM node:20-alpine AS builder
WORKDIR /app

COPY package.json package-lock.json .npmrc ./
RUN --mount=type=cache,id=manager-web-npm,target=/root/.npm \
    npm ci --prefer-offline --no-audit --no-fund

# Nginx 配置和测试变更不影响 Vue 编译。
COPY .env .env.production babel.config.js vue.config.js jsconfig.json ./
COPY src ./src
COPY public ./public
RUN --mount=type=cache,id=manager-web-webpack,target=/app/.webpack_cache,sharing=locked \
    npm run build && mv dist/generator /generator

# 字体和系统依赖只在基础镜像变更时更新。
FROM nginx:1.27-alpine AS dependencies
RUN sed -i 's|dl-cdn.alpinelinux.org|mirrors.aliyun.com|g' /etc/apk/repositories \
    && apk add --no-cache fontconfig
COPY public/generator/static/fonts/*.ttf /usr/share/fonts/
RUN fc-cache -f

FROM ${RUNTIME_BASE} AS runner
COPY --link docker/nginx.conf.template /etc/nginx/nginx.conf.template
COPY --link --chmod=755 docker/start.sh /start.sh

# 生成器资源单独分层，保留 Vue 输出的压缩文件。
COPY --link --from=builder /generator/ /usr/share/nginx/html/generator/
COPY --link --from=builder /app/dist/ /usr/share/nginx/html/

EXPOSE 80
CMD ["/start.sh"]
