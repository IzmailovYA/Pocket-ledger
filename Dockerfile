# --- Этап 1: Сборка (Build stage) ---
FROM maven:3.9.6-eclipse-temurin-17 AS builder
WORKDIR /app

COPY pom.xml .
RUN mvn dependency:go-offline -B

COPY src ./src
RUN mvn clean package -DskipTests

# --- Этап 2: Запуск (Runtime stage) ---
FROM eclipse-temurin:17-jre-alpine
WORKDIR /app

COPY --from=builder /app/target/pocket-ledger-1.0.0.jar app.jar

ENTRYPOINT ["java", "-cp", "app.jar", "pocketledger.TerminalApp"]