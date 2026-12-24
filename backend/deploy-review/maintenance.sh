#!/bin/sh
set -eu
umask 077
cd "$(dirname "$0")"
db() { docker compose exec -T db "$@"; }
case "${1:-}" in
  backup)
    : "${BACKUP_DIR:?use an encrypted directory outside the checkout}"
    test -d "$BACKUP_DIR"
    folder=$(mktemp -d "$BACKUP_DIR/nexa.XXXXXXXX")
    db pg_dump -U bootstrap -d nexa --format=custom > "$folder/data.dump"
    db pg_restore --list < "$folder/data.dump" >/dev/null
    (cd "$folder" && sha256sum data.dump > data.sha256)
    printf '%s\n' "$folder"
    ;;
  restore-test)
    folder=${2:?backup folder}
    (cd "$folder" && sha256sum -c data.sha256)
    name="rehearsal_$(date +%s)"
    db createdb -U bootstrap "$name"
    db pg_restore --exit-on-error --single-transaction -U bootstrap -d "$name" < "$folder/data.dump"
    db psql -X -U bootstrap -d "$name" -v ON_ERROR_STOP=1 -c "select current_database(),count(*) from information_schema.tables where table_schema not in ('pg_catalog','information_schema')"
    ;;
  monitor)
    docker compose ps --format '{{.Service}} {{.Health}}'
    db pg_isready -U bootstrap -d nexa
    ;;
  *) echo "Expected backup, restore-test or monitor" >&2; exit 2 ;;
esac
