# TV3 VPS deployment runbook · revision 1

DEFERRED_AWAITING_VPS. No target or public runtime has been approved. The lab launcher is local only.
Never use direct-disposable-test, fixture SQL, premium-lab migrations, the local CA or generated lab identities on a public host.
The release-review profile is for offline packaging and proxy checks only. No serving profile is certified.

## Local validation

Use backend/deploy-review. Set EXPECTED_SHA256 from the signed-off package, SERVER_NAME=review.invalid and SECRET_ROOT to a private rehearsal directory outside Git. Validate with docker compose config --quiet.
Build in a temporary directory containing only Dockerfile, .dockerignore and the verified backend.jar.
Run docker build --network=none --build-arg EXPECTED_SHA256=$EXPECTED_SHA256 -t nexa-review:862cc5a .
Verify docker run --rm --network none --entrypoint sha256sum nexa-review:862cc5a /srv/backend.jar.
Caddy validation and sh -n maintenance.sh run in isolated containers. The proxy accepts only /api/v1/* and /realtime routes, caps requests at 32 MB and binds loopback. TLS internal is rehearsal-only.
The API healthcheck verifies a TCP listener. Before routing requests add authenticated readiness for schema, storage, JWKS and dependency health. Proxy validation alone does not prove readiness.

## Gates before a future cutover

1. Confirm owner, host fingerprint, region, approved DNS, capacity, SSH access restrictions, clock, disk and backup policy. Require a trusted certificate with correct SAN and renewal monitoring. Rehearse WSS upgrade and TLS from two networks.
2. Allow only approved HTTPS ingress. Keep Postgres, bootstrap, admin, actuator and internal services private. Replace the loopback/internal certificate template only after authorization. Enforce per-account, source and operation rate limits upstream and in the application with 429 tests. No approved quotas or production limiter yet.
3. Inject independent secrets from the secret manager as bootstrap and application files. Provision restricted nexa_app separately. Require owner-issued JWT issuer/audience/JWKS, signing material and cursor rotation keys. Never log authorization, payloads, coordinates, voice, cookies, signed URLs or keys. Monitor 401/403/429/503 counts, saturation, storage, failed migration and WSS reconnect rates.
4. Inspect migrations and verify checksums against an approved lineage. Use a dedicated migration role. Do not enable automatic Flyway or use a lab history as the upgrade path. Rehearse the approved upgrade twice on a restored clone and prove referential integrity and V1 preservation. No shared upgrade authorized.
5. Use encrypted persistent storage. The media volume at /var/lib/nexa/media reserves a mount only. Validate UID 10001 access, provider binding, capacity, retention, file integrity and a consistent database/media backup before activation. Lab bytea is disposable.
6. With BACKUP_DIR outside Git on encrypted storage, run sh maintenance.sh backup, retain the digest separately and rehearse sh maintenance.sh restore-test /absolute/backup/path. Snapshot media at the same write barrier. Compare row digests and object inventory. Run sh maintenance.sh monitor. Rotate local logs within Compose limits.
7. If health, authority, TLS or replay checks fail, drain traffic, turn flags off and retain existing volumes. Roll back to the previous verified image only with schema compatibility. Otherwise restore to an isolated database and media snapshot, reconcile later writes and obtain cutover approval. Never delete the original volume.
