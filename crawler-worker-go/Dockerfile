FROM golang:1.25-bookworm AS builder
WORKDIR /src
ENV PLAYWRIGHT_DRIVER_PATH=/ms-playwright-driver
COPY go.mod go.sum ./
RUN go mod download
RUN go run github.com/playwright-community/playwright-go/cmd/playwright --version
COPY . .
RUN go build -o /out/crawler-worker ./cmd/worker

FROM debian:bookworm-slim
WORKDIR /app
ENV PLAYWRIGHT_DRIVER_PATH=/ms-playwright-driver
COPY --from=builder /out/crawler-worker /app/crawler-worker
COPY --from=builder /ms-playwright-driver /ms-playwright-driver
CMD ["/app/crawler-worker"]
