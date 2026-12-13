#!/usr/bin/env sh
# The evaluation command (u5; twin of scripts/evaluate.ps1). Not part of mvnw verify.
# Builds the evaluation runner (evaluation/pom.xml; the module's own tests are skipped here because its
# `verify` already ran them), starts it against the running stack and exits with the program's status:
#   0 PASS (NFR1, NFR3 and NFR4 all met)   1 FAIL (a finding about answers or speed)
#   2 could not run, or an unexpected failure (no verdict is printed)
# Needs: the stack up (docker compose up -d --build), LM Studio running with the chat and embedding models
# loaded, and a quiet machine, because the questions compete for the chat model.
# The API key is read from the environment (API_KEY) or from the uncommitted .env, handed to the program
# through its process environment (never on the command line) and never printed.
# BASE_URL (default http://127.0.0.1:8080), READY_TIMEOUT (seconds, default 600) and QUESTION_TIMEOUT
# (seconds, default 90) are passed through from the environment.
set -eu

ROOT="$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)"

fail() {
    echo "evaluate: FAILED - $1" >&2
    exit 2
}

if [ -z "${API_KEY:-}" ] && [ -f "$ROOT/.env" ]; then
    API_KEY="$(sed -n 's/^[[:space:]]*API_KEY[[:space:]]*=[[:space:]]*//p' "$ROOT/.env" | tail -n 1 | tr -d '\r')"
fi
[ -n "${API_KEY:-}" ] || fail "API_KEY is not set in the environment or in .env"
export API_KEY

echo "evaluate: building the runner"
sh "$ROOT/mvnw" -f "$ROOT/evaluation/pom.xml" -q -DskipTests package || fail "the runner build failed"

JAR="$ROOT/evaluation/target/evaluation-runner.jar"
[ -f "$JAR" ] || fail "the runner jar was not built at $JAR"

JAVA=java
if [ -n "${JAVA_HOME:-}" ]; then
    JAVA="$JAVA_HOME/bin/java"
fi

echo "evaluate: running"
exec "$JAVA" -jar "$JAR"
