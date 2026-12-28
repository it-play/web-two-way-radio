# Needs ./gradlew :server:installDist first. The result runs on any processor, so CI can build it for the Mac server.
FROM eclipse-temurin:25-jre
RUN useradd --system app && mkdir -p /data/audio && chown app /data/audio
COPY build/install/server /app
USER app
EXPOSE 8080
# The image has no curl.
HEALTHCHECK --interval=5s --timeout=3s --start-period=30s --retries=6 \
  CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/8080 && printf 'GET /health HTTP/1.0\\r\\n\\r\\n' >&3 && grep -q '\"status\":\"UP\"' <&3"]
CMD ["/app/bin/server"]
