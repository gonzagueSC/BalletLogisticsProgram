# The web server as one image for the hosting platform. Settings come from the platform's environment variables
# (see server/.env.example); nothing secret is built in. Same Java distribution as the checks (Temurin 26).
FROM eclipse-temurin:26-jdk AS build
WORKDIR /src
COPY . .
RUN ./gradlew --no-daemon -q :server:installDist

FROM eclipse-temurin:26-jre
RUN useradd --system --no-create-home pointehq
COPY --from=build /src/server/build/install/server /app
USER pointehq
ENV PORT=8080
# Java takes a quarter of the instance's memory by default (128 MB on a 512 MB instance); the server is all it runs
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75"
# the platform checks GET /health
EXPOSE 8080
CMD ["/app/bin/server"]
