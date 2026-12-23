# TV3 blockers and recovery

See [runtime](TV3_FINAL_RUNTIME_MANIFEST.md) and [results](TV3_FINAL_STAGING_ACCEPTANCE_REPORT.md).

|Owner|Status|Exit condition|
|---|---|---|
|TV3 and device holders|BLOCKED|Two authorized phones on trusted subnet prove independent HTTPS and authenticated WSS before certificate expiry. Check for DHCP or AP isolation first.|
|TV1 Quốc Đạt|BLOCKED|Accept exact Android profile, draft retention, session and avatar revision against this runtime.|
|TV2 Tiến Đạt|BLOCKED|Accept exact GROUP v2, H06 and MEDIA DTOs and verify Android transport. MEDIA WSS input is unsupported.|
|All owners|PARTIAL|Record combined APK hash, two-device scenarios and independent sign-off. Publishing reports does not grant approval.|

Resolved locally on 2026-12-15 UTC. Old expired leaf and old binary remain isolated. Initial disposable app startup failed on missing GROUP cursor TTL. See timestamped app-first.log. Supplied tested GROUP limits, app healthy at 03:30:27. Initial IP handshake failed before HTTP. Added tracked compose.lan.yaml with default SNI and fresh certificate. Verified TLS by 03:31:53. Direct firewall command lacked admin privileges. Scoped elevated wireless rule subsequently verified. PNG returned 413 at 03:33:27 with server request f312e7ae-ddad-4d57-9f52-a047ae45350f. Enabled multipart as in the regression harness, recreated only app, reverified identical JAR and retried successfully. Preserve these environment settings on recreation.

Follow [device steps](TV3_ANDROID_AB_ACCEPTANCE.md). Do not repurpose the previous Day 7 project, share private files, or promote this candidate to production.
