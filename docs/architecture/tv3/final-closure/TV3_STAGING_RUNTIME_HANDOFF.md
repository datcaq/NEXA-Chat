# TV3 staging · 2026-12-15 UTC

**NETWORK_BLOCKED for Android.** The previous origin https://192.168.1.17:19443 and wss://192.168.1.17:19443/realtime is not currently reachable on the host. Wi-Fi changed to 172.172.15.215/19 with gateway 172.172.0.1 and Windows profile Public. No authorization for public ingress. No replacement origin advertised. The inbound rule remains Private wireless, TCP 19443, local 192.168.1.17 and remote 192.168.1.0/24. No port was opened or stack changed on 18443.

## Runtime identity

Project nexa-tv3-closure-df54be8322. Existing app, database and proxy restarted with Docker Desktop. At 06:31:20 UTC, all services were healthy internally. Caddy port bindings 443/tcp and 80/tcp were empty, Windows listener count on 19443 was zero. PostgreSQL port 5432 has no host binding.

|Service|Container ID|Start UTC|Image digest SHA-256|
|---|---|---|---|
|app|0a968162562bae2e074d282dbba3e583dd4cc46e96685e58dfa751587681cbd7|06:15:34.591419304|a1f290685211bdddc1bae17d9de360807e6e2c21db84111d9420416786905e9c|
|db|3ae14da1d4b5c382718ef3034c56f7a495148c9457df8fe7a54210cfa26bb7c5|06:15:34.685056636|f2f98726820d0342055351c6e9d36e705f5bfffb3dd53ff556325114b08afb6d|
|proxy|08c1d35432623691498b9bb5b54228ddc1b874f04128c62e918939bf3a1f8db0|06:15:34.600160554|4c6e91c6ed0e2fa03efd5b44747b625fec79bc9cd06ac5235a779726618e530d|

Approved executable 1ee61f3664b5e3b455eeeeab22171dc565b28b05. Mounted /run/stage/backend.jar SHA-256 7bd031d11fcb18cee2ba1d474c00f04e60f133c1f36dff056b5fe5fca3453db9. PostgreSQL 16.16 database nexa_day7_android_disposable on the project pgdata volume. Disposable initialization included V1–V6 and auxiliary schemas via 14 files. Flyway is disabled on this existing stack. SQL counts after restart were 4 DIRECT messages, 2 GROUP messages, 2 linked uploads and 1 private avatar. For runtime settings see [inventory](../TV3_FINAL_RUNTIME_MANIFEST.md).

## Internal checks

With no host listener, the client transported TLS bytes via docker exec -i into the scoped proxy container and connected to Caddy's internal 443. Explicit CA trust plus server name nexa-stage.test, normal SAN and chain validation. No plaintext HTTP fallback. Successful TLS 1.2 and 1.3 negotiations do not prove every older protocol was probed. GET /.well-known/jwks.json 200, anonymous GET /api/v1/users/me 401, invalid WSS 401. Two distinct fixture logins returned their own profiles. Three authenticated READY generations included reconnect. Logout invalidated HTTP and WSS for the first account. The second retained access to DIRECT sequences 1–4, including both attachments on sequence 3. No physical-client claim.

Leaf SAN DNS nexa-stage.test and IP 192.168.1.17, SHA-256 fdf5ee3342f75a504566523575c7da57494608193b89ea160f97c3a6fc448786. Expires 2026-12-22 03:28:47 UTC. CA DER SHA-256 8e39e0fb9bd9aac463bc6c401a33406c7f731694a59495810e3cc9a8fadc09bc. The CA does not make a different IP valid.

## Device handoff

TV3 must restore an approved private route first. Only distribute the public tv3-ca.crt from %LOCALAPPDATA%/nexa-tv3-closure-df54be8322 on a private channel. Verify the DER hash separately before installation via Android Settings → Security → Install a certificate → CA certificate. Never distribute the runtime folder. Do not install the leaf, change release trust or bypass any prompt. Remove test trust after acceptance.

ADB devices -l found no authorized devices. After USB debugging authorization record each physical device separately. Use the approved combined Android commit, explicit HTTPS origin with trailing slash, debug-only nexaDisposableUserCa=true and nexaAuthBaseUrl, and verify the WSS origin separately. See [device procedure](../TV3_ANDROID_AB_ACCEPTANCE.md). Require current APK hash and successful independent TLS from each phone. TV1 verifies [profile and privacy](TV3_USER_API_FINAL_SECURITY_REVIEW.md), TV2 verifies [rejoin](TV3_GROUP_FIRST_DELIVERY_CONTRACT.md), [retirement](TV3_H06_REVOCATION_CONTRACT.md) and [MEDIA](TV3_MEDIA_FINAL_CONTRACT.md).
