FROM eclipse-temurin:21-jre-jammy@sha256:a1f290685211bdddc1bae17d9de360807e6e2c21db84111d9420416786905e9c
WORKDIR /srv
COPY backend.jar /srv/backend.jar
ARG EXPECTED_SHA256
RUN test "${#EXPECTED_SHA256}" -eq 64 && printf '%s  backend.jar\n' "$EXPECTED_SHA256" | sha256sum -c -
USER 10001:10001
ENTRYPOINT ["java","-XX:MaxRAMPercentage=65","-jar","/srv/backend.jar"]
