# Runtime image only: the jar is built by Maven (mvn verify) before docker build.
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S app && adduser -S app -G app
USER app
COPY target/LMSUsers-0.0.1-SNAPSHOT.jar app.jar
# Build commit, shown by /api/public/environment (after COPY so it does not invalidate the layers above)
ARG GIT_COMMIT=local
ENV APP_COMMIT=$GIT_COMMIT
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=5s --start-period=90s --start-interval=2s --retries=3 \
    CMD wget -q -O /dev/null http://127.0.0.1:8080/actuator/health
ENTRYPOINT ["java", "-jar", "app.jar"]
