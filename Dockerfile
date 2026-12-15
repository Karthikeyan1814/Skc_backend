# ========================================================
# Optimized Multi-Stage Dockerfile for Spring Boot 4 / Java 21
# Ready for Railway, Render, AWS App Runner, and Docker
# Project: SKC-Backend-Files
# ========================================================

# --------------------------------------------------------
# Stage 1: Resolve dependencies & build executable JAR
# --------------------------------------------------------
FROM maven:3.9.6-eclipse-temurin-21 AS build
WORKDIR /app

# Cap Maven heap so low-memory cloud builders (e.g. 512MB Render) avoid OOM (exit 137)
ENV MAVEN_OPTS="-Xms64m -Xmx384m -XX:+UseSerialGC"

# Cache Maven dependencies before copying application source
COPY pom.xml .
RUN mvn dependency:go-offline -B -Dorg.slf4j.simpleLogger.log.org.apache.maven.cli.transfer.Slf4jMavenTransferListener=warn

# Copy source and build production JAR (preserving -parameters via pom.xml)
COPY src ./src
RUN mvn clean package -DskipTests -B -Dorg.slf4j.simpleLogger.log.org.apache.maven.cli.transfer.Slf4jMavenTransferListener=warn

# --------------------------------------------------------
# Stage 2: Minimal, non-root JRE runtime
# --------------------------------------------------------
FROM eclipse-temurin:21-jre-jammy
WORKDIR /app

# Dedicated non-root user
RUN addgroup --system spring && adduser --system --ingroup spring spring
USER spring:spring

# Copy compiled fat JAR from build stage
COPY --from=build /app/target/*.jar app.jar

# Dynamic PORT (Railway, Render, AWS App Runner set PORT automatically; defaults to 8080)
ENV PORT=8080
ENV SPRING_PROFILES_ACTIVE=prod
EXPOSE 8080

# Container-aware JVM memory scaling (safe on 512MB Render AND 1GB-2GB+ Railway / App Runner)
ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:InitialRAMPercentage=25.0 -XX:MaxRAMPercentage=70.0 -Djava.security.egd=file:/dev/./urandom"

# Launch Spring Boot with active 'prod' profile (application-prod.properties) + optional Render Secret File override
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -Dserver.port=${PORT} -Dspring.profiles.active=${SPRING_PROFILES_ACTIVE} -Dspring.config.additional-location=optional:file:/etc/secrets/application.properties,optional:file:/etc/secrets/ -jar app.jar"]
