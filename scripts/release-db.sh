#!/bin/sh
# Backup helper for scripts/release.ps1 (step 4). Runs INSIDE the db container:
#   docker compose exec -T db sh /tmp/release-db.sh <file-name>
# Dumps the docassistant database in custom format to /tmp/<file-name>, then checks the dump with
# pg_restore --list. It needs no PostgreSQL client and no password on the host: it uses the container's
# own POSTGRES_USER over the local socket. Prints only the number of listing lines; exits non-zero on
# any failure or an empty listing.
set -eu

file="${1:-}"
case "$file" in
  ''|*/*|*..*) echo "release-db: a plain file name is required" >&2; exit 2 ;;
esac

pg_dump -U "$POSTGRES_USER" -Fc -f "/tmp/$file" docassistant
lines=$(pg_restore --list "/tmp/$file" | grep -c -v -e '^;' -e '^$' || true)
if [ "$lines" -lt 1 ]; then
  echo "release-db: the dump listing is empty" >&2
  exit 1
fi
echo "$lines"
