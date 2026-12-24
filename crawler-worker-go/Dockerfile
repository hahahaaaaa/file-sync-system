# 运行时基础镜像（默认 debian:bookworm-slim）
ARG PLAYWRIGHT_DRIVER_IMAGE=debian:bookworm-slim
# playwright-go v0.5200.1 固定要求 1.52.0 版 driver
ARG PLAYWRIGHT_VERSION=1.52.0

# 组装 Playwright driver 目录。
# 官方 Azure CDN（playwright.azureedge.net / *.azureedge.net）已于 2025 年退役，
# 旧地址全部 404，playwright-go 自带的下载逻辑因此失效。driver 目录布局为：
#   <driver>/package/cli.js  +  <driver>/node
# 前者来自 npm 包 playwright-core，后者用 Node 官方镜像里的 node 二进制，
# 组装好后 playwright-go 的 isUpToDateDriver 会直接跳过 CDN 下载。
FROM node:22-bookworm-slim AS driver
ARG PLAYWRIGHT_VERSION
ARG HTTP_PROXY
ARG HTTPS_PROXY
ARG NO_PROXY
ENV http_proxy=${HTTP_PROXY} \
    https_proxy=${HTTPS_PROXY} \
    no_proxy=${NO_PROXY}
RUN mkdir -p /ms-playwright-driver \
    && cd /ms-playwright-driver \
    && npm pack "playwright-core@${PLAYWRIGHT_VERSION}" \
    && tar -xzf "playwright-core-${PLAYWRIGHT_VERSION}.tgz" \
    && rm -f "playwright-core-${PLAYWRIGHT_VERSION}.tgz" \
    && cp "$(command -v node)" /ms-playwright-driver/node \
    && chmod +x /ms-playwright-driver/node \
    && /ms-playwright-driver/node /ms-playwright-driver/package/cli.js --version

FROM golang:1.25-bookworm AS builder

# 部署机无法直连 proxy.golang.org，走国内代理（可用 --build-arg 覆盖）
ARG GOPROXY=https://proxy.golang.org,direct
ENV GOPROXY=${GOPROXY}

# 构建机无直连外网时，通过 build-arg 传入代理，供 go mod download 使用。
ARG HTTP_PROXY
ARG HTTPS_PROXY
ARG NO_PROXY
ENV HTTP_PROXY=${HTTP_PROXY} \
    HTTPS_PROXY=${HTTPS_PROXY} \
    NO_PROXY=${NO_PROXY}
ENV PLAYWRIGHT_DRIVER_PATH=/ms-playwright-driver
COPY --from=driver /ms-playwright-driver /ms-playwright-driver
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
# driver 已就绪时该命令只做版本校验，不会访问 CDN。
RUN go run github.com/playwright-community/playwright-go/cmd/playwright --version
COPY . .
RUN go build -o /out/crawler-worker ./cmd/worker

FROM ${PLAYWRIGHT_DRIVER_IMAGE}
WORKDIR /app
ENV PLAYWRIGHT_DRIVER_PATH=/ms-playwright-driver
# Go 的 HTTPS 请求需要系统 CA；debian:bookworm-slim 默认没有。
COPY --from=builder /etc/ssl/certs/ca-certificates.crt /etc/ssl/certs/ca-certificates.crt
COPY --from=builder /out/crawler-worker /app/crawler-worker
COPY --from=builder /ms-playwright-driver /ms-playwright-driver
CMD ["/app/crawler-worker"]
