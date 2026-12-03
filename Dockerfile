# syntax=docker/dockerfile:1
# Single-container image for free hosting (for example Render): Nginx serves the website and
# forwards /api to the Spring Boot backend running in the same container, exactly like the
# two-container docker-compose setup. The database is external (for example Neon PostgreSQL).

FROM node:22-alpine AS web
WORKDIR /src
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ .
RUN npm run build

FROM maven:3.9-eclipse-temurin-21 AS api
WORKDIR /src
COPY backend/pom.xml .
RUN mvn -q -B dependency:go-offline
COPY backend/src ./src
RUN mvn -q -B -DskipTests package && cp target/leave-management-system-*.jar /app.jar

FROM eclipse-temurin:21-jre-jammy
RUN apt-get update \
    && apt-get install -y --no-install-recommends nginx gettext-base \
    && rm -rf /var/lib/apt/lists/* /etc/nginx/sites-enabled/default
COPY --from=api /app.jar /app/app.jar
COPY --from=web /src/dist /usr/share/nginx/html
COPY deploy/nginx.conf.template /app/nginx.conf.template
COPY deploy/start.sh /app/start.sh
RUN sed -i 's/\r$//' /app/start.sh && chmod +x /app/start.sh
# Small-memory settings for free plans (512 MB RAM).
ENV PORT=10000 \
    DB_POOL_SIZE=5 \
    JAVA_TOOL_OPTIONS="-Xmx256m -Xss512k -XX:MaxMetaspaceSize=192m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:+ExitOnOutOfMemoryError"
EXPOSE 10000
CMD ["/app/start.sh"]
