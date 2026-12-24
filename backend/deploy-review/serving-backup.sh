#!/bin/sh
# PostgreSQL holds the authoritative binary store. Do not use for external blob providers.
set -eu
umask 077
cd "$(dirname "$0")"
compose() { docker compose -f compose.serving.yaml "$@"; }
db() { compose exec -T db "$@"; }
case "$1" in
 backup)
  : "${BACKUP_DIR:?private encrypted directory required}"
  : "${RETENTION_DAYS:?supply reviewed retention}"
  case "$RETENTION_DAYS" in ''|*[!0-9]*|0) exit 2;; esac
  test -d "$BACKUP_DIR"
  dest=$(mktemp -d "$BACKUP_DIR/serving.XXXXXXXX")
  db pg_dump --format=custom -U bootstrap -d nexa > "$dest/db.dump"
  db pg_restore --list < "$dest/db.dump" >/dev/null
  printf '%s\n' "$RETENTION_DAYS" > "$dest/retention-days"
  sha256sum compose.serving.yaml serving-overlay.sql Caddyfile.serving > "$dest/config.refs"
  (cd "$dest" && sha256sum config.refs retention-days db.dump > SHA256SUMS)
  printf '%s\n' "$dest"
  ;;
 restore-test)
  dest=$2
  (cd "$dest" && sha256sum -c SHA256SUMS)
  name="restore_$(date +%s)_$$"
  db createdb -U bootstrap "$name"
  db pg_restore --single-transaction -e -U bootstrap -d "$name" < "$dest/db.dump"
  db psql -X -U bootstrap -d "$name" -v ON_ERROR_STOP=1 < restore-check.sql
  ;;
 monitor)
  compose ps --format '{{.Service}} {{.Health}}'
  compose exec -T api bash -ec 'exec 3<>/dev/tcp/127.0.0.1/8080; key=$(cat /run/secrets/tv3_metrics); [[ $key =~ ^[a-f0-9]{64}$ ]]; printf "GET /internal/metrics HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer %s\r\nConnection: close\r\n\r\n" "$key" >&3; cat <&3'
  ;;
 *) exit 2 ;;
esac
