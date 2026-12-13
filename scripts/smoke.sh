#!/usr/bin/env sh
# Smoke check of a running stack (twin of scripts/smoke.ps1).
# Uploads samples/skeleton-sample.pdf, polls until its status is "ready" (up to 300 s), asks
# "When is the Aurora project launch date?" and checks that a citation names skeleton-sample.pdf
# page 2. Prints the question's client-side duration. Then checks that the document list contains the
# sample and deletes it (204), so the run leaves nothing behind. Exits non-zero on any failure.
# The API key is read from the environment (API_KEY) or from .env, and is never printed.
# Needs: curl, sed, grep, date.
set -eu

BASE_URL="${BASE_URL:-http://127.0.0.1:8080}"
READY_TIMEOUT_SECONDS="${READY_TIMEOUT_SECONDS:-300}"
ROOT="$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)"
SAMPLE="$ROOT/samples/skeleton-sample.pdf"
QUESTION='When is the Aurora project launch date?'

fail() {
    echo "smoke: FAILED - $1" >&2
    exit 1
}

if [ -z "${API_KEY:-}" ] && [ -f "$ROOT/.env" ]; then
    API_KEY="$(sed -n 's/^[[:space:]]*API_KEY[[:space:]]*=[[:space:]]*//p' "$ROOT/.env" | tail -n 1 | tr -d '\r')"
fi
[ -n "${API_KEY:-}" ] || fail "API_KEY is not set in the environment or in .env"
[ -f "$SAMPLE" ] || fail "sample PDF not found at $SAMPLE"

echo "smoke: uploading samples/skeleton-sample.pdf"
# The last line is the HTTP status. A 409 means an earlier run left the sample behind (u3 duplicate
# detection): the smoke check then uses that document and deletes it at the end.
upload="$(curl -s -w '\n%{http_code}' -H "X-API-Key: $API_KEY" -F "file=@$SAMPLE;type=application/pdf" \
    "$BASE_URL/api/v1/documents")" || fail "upload failed"
upload_status="$(printf '%s' "$upload" | tail -n 1)"
upload_body="$(printf '%s' "$upload" | sed '$d')"
case "$upload_status" in
    202) id="$(printf '%s' "$upload_body" | sed -n 's/.*"id":"\([0-9a-f-]*\)".*/\1/p')" ;;
    409)
        id="$(printf '%s' "$upload_body" | sed -n 's/.*"existingDocumentId":"\([0-9a-f-]*\)".*/\1/p')"
        echo "smoke: the sample is already in the library as $id; reusing it"
        ;;
    *) fail "upload returned HTTP $upload_status" ;;
esac
[ -n "$id" ] || fail "upload response has no document id"
echo "smoke: document $id accepted"

deadline=$(( $(date +%s) + READY_TIMEOUT_SECONDS ))
while :; do
    doc="$(curl -s -f -H "X-API-Key: $API_KEY" "$BASE_URL/api/v1/documents/$id")" || fail "status lookup failed"
    status="$(printf '%s' "$doc" | sed -n 's/.*"status":"\([a-z]*\)".*/\1/p')"
    [ "$status" = "ready" ] && break
    [ "$status" = "failed" ] && fail "ingestion failed: $doc"
    [ "$(date +%s)" -lt "$deadline" ] || fail "document not ready within ${READY_TIMEOUT_SECONDS} s (status $status)"
    sleep 2
done
echo "smoke: document is ready"

started="$(date +%s)"
answer="$(curl -s -f -H "X-API-Key: $API_KEY" -H 'Content-Type: application/json' \
    -d "{\"question\":\"$QUESTION\"}" "$BASE_URL/api/v1/questions")" || fail "question request failed"
finished="$(date +%s)"
echo "smoke: question answered in $(( finished - started )) s"

printf '%s' "$answer" | grep -q '"answered":true' || fail "the service did not answer the known question"
# Citation fields are serialised in the order documentId, fileName, page, excerpt.
printf '%s' "$answer" | grep -Eq '"fileName":"skeleton-sample\.pdf","page":2[,}]' \
    || fail "no citation of skeleton-sample.pdf page 2"
echo "smoke: the answer cites skeleton-sample.pdf page 2"

# u3 library management: the sample is listed, then deleted, so the smoke run leaves nothing behind.
library="$(curl -s -f -H "X-API-Key: $API_KEY" "$BASE_URL/api/v1/documents")" || fail "document list failed"
printf '%s' "$library" | grep -q "\"id\":\"$id\"" || fail "the document list does not contain $id"
echo "smoke: the document list contains $id"

delete_status="$(curl -s -o /dev/null -w '%{http_code}' -X DELETE -H "X-API-Key: $API_KEY" \
    "$BASE_URL/api/v1/documents/$id")"
[ "$delete_status" = "204" ] || fail "delete returned HTTP $delete_status, expected 204"
echo "smoke: document $id deleted"
echo "smoke: PASSED - cited answer, listed and deleted"
