FROM debian:bookworm-slim
ARG HTTP_PROXY
ARG HTTPS_PROXY
RUN apt-get update \
 && apt-get install -y --no-install-recommends xdotool python3 ca-certificates \
 && rm -rf /var/lib/apt/lists/*
COPY server.py /server.py
EXPOSE 8090
CMD ["python3", "/server.py"]
