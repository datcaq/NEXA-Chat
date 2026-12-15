# TV3 staging acceptance on 2026-12-15

**PARTIAL.** [Runtime and exact artifact](TV3_FINAL_RUNTIME_MANIFEST.md) · [Devices](TV3_ANDROID_AB_ACCEPTANCE.md) · [Blockers](TV3_FINAL_BLOCKER_REGISTER.md)

All network probes below used the host's LAN address from Windows with a dedicated trusted CA. G4–G11 and G14 refer to the host client only. Physical and independent LAN acceptance are separate.

|Gate|Result|Evidence|
|---|---|---|
|G1|PASS|Original JAR matches mounted SHA-256 and verified source archive|
|G2|PASS|Fresh PostgreSQL 16.16, 14 bootstrap mounts, post-restart SQL|
|G3|PASS|Healthy db, app and proxy, JWKS 200 and anonymous profile 401|
|G4|PASS|TLS 1.3 chain, IP SAN, login and current profile|
|G5|PASS|Invalid upgrade 401, authenticated A/B/C READY, separate generations, reconnect|
|G6|PASS|Unicode PATCH, stale 409, GET, omission and explicit null, SQL version 3|
|G7|PASS|Multipart PNG, owner retrieval, C 404 on own empty resource, one A row|
|G8|PASS|Bidirectional WSS TEXT, ACK, LIVE, replay, restart and REST recovery|
|G9|PASS|Invite, accept, current authority, REST and WSS v2, history, H06 and denial|
|G10|PASS|Attachment-only DIRECT REST, two links, replay, reordered 409, HISTORY and LIVE|
|G11|PASS|Logout, DB revocation, socket closure, old HTTPS and WSS 401, unaffected A2 and B|
|G12|NOT RUN|Physical A absent|
|G13|NOT RUN|Physical B absent|
|G14|PASS|C denied DIRECT history, subscription, attachment download and GROUP authority|
|G15|BLOCKED|Independent TV1 and TV2 acceptance outstanding|
|G16|PARTIAL|Host passed, Android and external LAN not verified|

## Disposable evidence, UTC

Local first2.log, profile.log, avatar.log, group.log, media.log, revocation.log and events.log contain status and correlation. The server did not echo a request ID header on successful calls. Client request IDs are separate from server error IDs. Initial DIRECT probe used operation identifiers. No server IDs inferred.

- 03:31:53–03:32:20. Existing guarded fixture and A/B friendship, C unrelated. A 13d20174-632f-4e31-9b96-6c61b227c7d6 and B 9269939f-d5ee-4598-bfc4-d575350d4aa7. Conversation 77b64da0-0460-4cf9-85f1-823109d3019e. Sequences 1 and 2 persisted as 90cd66aa-fc5d-4226-bfdc-3a7b8c41e5e2 and ff86f83b-913e-46d6-844e-b3268cb03619. Expected temporary 502 during controlled stack restart cleared before history and READY checks.
- 03:33:26. A version 0 to 1, stale conflict server ID 9423520e-b063-479d-8b20-9f8122ecd872. Two more changes reached 3. Avatar POST client 88223ad4-2704-4ca4-9494-ff81e6a62986 at 03:34:25. Owner read 48 by 48 pixels. C had no avatar.
- 03:34:47–50. GROUP 9afae8c5-f313-402d-a2ed-164bd65b4caa created with key 1034c33f-fb5f-4c9b-aaba-c416fa3f3880. REST and WSS messages 82776080-9def-41bf-8f11-7a9a9ced0021 and 632caa25-6349-4ae4-a32f-615b9e2dec2a matched history and SQL sequences 1 and 2. B period 15f4efb5-1640-473f-aded-1204eda2ae12 removed, exact subscription dad5d918-b0e4-43cd-a36c-9bb06f1e5b8c retired, authority/history and new subscription denied 404.
- 03:35:08–09. MEDIA key fdc14036-5156-4b32-bf1a-beb195e33631, message 0b390ecb-2dc3-405e-a23e-45b8c600c5f0 at sequence 3. Ordered IDs 0a2d164f-2609-419d-9805-a2fa711bd34e and 826fc80e-2079-4fab-b867-ca26e0666714. ACK, LIVE and history matched. SQL showed both links and one fingerprint. B download 200, C 404. Reordered conflict server ID a0b42211-88c5-4665-b852-09077d9d66ce. No WSS MEDIA input.
- 03:36:04–10. DIRECT key 147c2e49-6ac0-45d2-9aaa-7947a4f51886 mapped to 777607e9-d7ae-4e2b-93a7-cca3ebf57b2d at sequence 4 exactly once. Revoked A socket closed. Separate A session and B remained usable. B recovered history after reconnect. At 03:37:14 JWKS and rejection checks still passed.
