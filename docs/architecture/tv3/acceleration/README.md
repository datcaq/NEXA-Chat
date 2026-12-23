# TV3 isolated backend experiments

Branch codex/tv3-premium-independent-backend-acceleration. Base deb021946835809d31b3bea8144ac6ac331fe714. Final tested HEAD d6d559ff542115e3deddc2aaba32362076b43206, tree bc37c6a4c25382396d73f2065c54f08edb8dd899, backend subtree 3e6ca34afd61954bfc7a8dcdb3754abeff056123. The evidence publication must have the same backend subtree. No changes to the V3.2 running lab.

**CANDIDATE_TESTED / PUBLIC_CONTRACT_PENDING**. The JAR contains transaction extension points and package-level scope helpers. New feature services, SQL and probe endpoints are test-classpath only. There is no Android parser change, new public capability, approved shared migration or production activation. The published branch is for engineering review.

|Area|Evidence and limits|
|---|---|
|Receipt and event processing|Concurrent DIRECT delivery deduplication, explicit delivery independent of committed progress, visible sender reconciliation, stable delivery ID and reaction revision read via authenticated HTTPS in two new JVMs. Revoked visibility rejects queued callbacks. [Vectors](events2.json). Event consumers are internal and scoped to the authenticated actor. No public WSS frames, peer delivery push or sender-facing HISTORY response. TV2 negotiation, ACK wire and disclosure mapping remain pending.|
|Reply|[Candidate](reply3.json) binds same-conversation target inside the existing SEND transaction. Tests include invisible target rollback, changed target, exact retry and viewer redaction. Identity only. No new Android representation. Link equality supplements the existing fingerprint only inside the candidate. No mixed legacy and experimental operation namespace acceptance.|
|Reaction|[Candidate](reaction2.json) stores one value per actor, message and visibility lineage. Optimistic revision, exact operation replay, durable event ID and fresh admission. Counts include only the caller. Peer aggregate privacy, emoji policy and public event semantics need approval.|
|GROUP MEDIA|[Candidate](groupmedia.json) validates captioned uploads with the existing media validator and uses disposable PostgreSQL bytea. Tests cover PDF, PNG, MP4 container, expired and invalid input, ordering, atomic rollback, membership retirement during upload, chunk recheck and denial after rejoin. No production object store, load test, media-only wire, automatic Inbox or LIVE attachment projection.|
|Location and voice|[Private typed drafts](typed.json) include strict coordinate validation, normalized fingerprint, bounded mono PCM WAV, digest, expiry and owner-only playback. Test limits are examples only. No typed sequence allocation, message settlement, cross-account playback or recipient HISTORY/LIVE until wire and content policy decisions.|
|Translation|Authorized lookup, consent, allowlist, budget, timeout and completion interfaces. Disabled and throwing provider tested. No external data transfer, successful translation, production quota or retention implementation.|
|Deployment|[Review-only configuration](../../../../backend/deploy-review/README.md). Compose config, network-disabled Caddy validation and shell syntax passed. Docker build with network disabled and checksum of /srv/backend.jar matched candidate-jar.sha256. A disposable PostgreSQL backup and restore to a separate rehearsal database preserved the same primary-key marker on both sides. No remote deployment or readiness claim.|

## Evidence

Java 21 and disposable PostgreSQL 16.16. Focused 29/29 included in full clean verify 368/368, exit 0, zero failures, errors or skips. Full cold reader PIDs 24236 and 5436. JAR SHA-256 8e5259e704c8646d417370957077b5af92f1e8ce929dcac9a4f41540a46b2a65. The build did not replace staging. Local logs and Surefire XML remain in accel-cold2 and accel-final1. The earlier failed runs remain separate.

Run from a clean checkout of the tested HEAD with Docker, PowerShell 7, Java 21 and a populated offline Maven cache. Run the verifier from the published checkout using Python 3.10+. Use new evidence directories each time. Independent builds can differ in archive timestamps.

```powershell
$pin='d6d559ff542115e3deddc2aaba32362076b43206'
foreach ($suite in 'GroupWss','Verify') {
  ./backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead $pin -Suite $suite -Maven (Get-Command mvn.cmd).Source -Jdk $env:JAVA_HOME -EvidenceRoot $env:TEMP -RunName "review-$suite"
}
python docs/architecture/tv3/acceleration/verify.py "$env:TEMP/review-GroupWss" "$env:TEMP/review-Verify" $pin
```

After the existing candidate schema, apply test resources in order events, reply, reaction, groupmedia, typed. The test creates this fixture on a disposable host. No new Flyway version. Do not install on shared or existing lab data.
