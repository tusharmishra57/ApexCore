FROM node:22-slim AS ui-build
WORKDIR /workspace/ui
COPY ui/package*.json ./
RUN npm ci
COPY ui/ ./
RUN npm run build

FROM maven:3.9-eclipse-temurin-21 AS java-build
WORKDIR /workspace
COPY pom.xml .
COPY src ./src
COPY --from=ui-build /workspace/ui/dist ./src/main/resources/static
RUN mvn -B -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=java-build /workspace/target/apex-core-0.0.1-SNAPSHOT.jar /app/app.jar
EXPOSE 10000
CMD ["sh", "-c", "exec java -Dserver.port=${PORT:-10000} -jar /app/app.jar"]
