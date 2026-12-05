#!/usr/bin/env bash
set -euo pipefail

if [[ "$POSTGRES_DB" != "nexa_day7_android_disposable" ]]; then
  printf 'Refusing to initialize a database outside the Day 7 disposable scope.\n' >&2
  exit 1
fi

for schema in /bootstrap/0*.sql; do
  psql -X --set=ON_ERROR_STOP=1 --single-transaction --username="$POSTGRES_USER" \
    --dbname="$POSTGRES_DB" --file="$schema"
done
