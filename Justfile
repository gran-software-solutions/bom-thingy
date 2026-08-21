set dotenv-load

default:
    @just --list

db-up:
    docker compose up -d db
    @until docker compose exec -T db pg_isready -U bom -d bom > /dev/null 2>&1; do sleep 0.5; done
    @echo "bom db ready on localhost:5434"

db-down:
    docker compose down

db-reset:
    docker compose down -v --remove-orphans
    just db-up

test:
    @./gradlew test

# Resolve class -> dependency mapping for a Gradle/Maven-style project
scan project=".": 
    @./gradlew :resolver:run --args="--project {{project}}"

# Same as scan, but also persists jars + classes into Postgres (docker compose db)
scan-db project=".": db-up
    @./gradlew :resolver:run --args="--project {{project}} --db"

# Only export the resolved classpath of the target project (no scanning)
classpath project=".":
    @./gradlew :resolver:run --args="--project {{project}} --export-only"

# Phase 2 POC: index the project's dependency set into Postgres
# (reuses local gradle-cache jars, downloads missing ones from Maven Central)
index project="../time-tracker-backend": db-up
    @./gradlew :indexer:run --args="--from-classpath {{project}}/build/bom-classpath.txt --cache-dir build/indexer-cache --db"

owners fqn: db-up
    @./gradlew :indexer:run --args="--query {{fqn}}" -q

# Browse indexed ownership in the browser (http://localhost:8090)
ui port="8090": db-up
    @./gradlew :indexer:run --args="--serve --port {{port}}" -q

clean:
    @./gradlew clean
