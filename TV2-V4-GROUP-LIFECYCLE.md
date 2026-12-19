# TV2 GROUP lifecycle handoff

Android parent `2c14d7cdc24edccf0f83a5a954e81fdecf066667`. TV3 publication `5f5d02c169aa96ca4ef030a352cb2dc4a91f17d4`, tested source `2211c9f0255072221b23854fdac0a149b74e7f4f`. Both backend trees are `e48045196242812e2d14426040b059eb7819aac1`.

## TV1 integration

* Keep references to `GroupLifecycle` in debug source only. It is absent from release. Validate the disposable release manifest and mounted JAR out of band. Require lifecycle enabled for the selected node and pass the verified SHA to `GroupLifecycle.attach`. No capability alias is registered. [Registry proposal](https://github.com/datcaq/NEXA-Chat/pull/41#issuecomment-7865848047).
* Use one object per current foreground Scope and room. Pass the existing auth owner, trusted template, configured bare HTTPS origin, main executor and an invalidation callback. Close on pause, account/session replacement, authority loss or room switch. There is no management UI in this change.
* Call `discover` first. Show management controls only after a validated response. Use `currentPeriod` for the selected target. Never use a profile ID as a membership period. Protect owner departure until transfer. Only the authenticated owner may transfer or remove a different member.
* Pass the same operation UUID and exact target pair on an explicit retry of an ambiguous transfer. Do not retry automatically. A false dispatch means no call was made. Status 0 means transport or decoding failure. Reconcile before resubmission. On 409 distinguish OWNER_TRANSFER_REQUIRED from TRANSFER_CONFLICT. Refresh on denial. A concealed 404 does not prove why access failed.
* On 204 invalidate the affected room's old role or period, call `list.groupChanged(group, period)` and rediscover before another operation. Close the old room on Leave. A successful Remove retires the target's membership, while the caller can refetch their own authority. Do not sign out other rooms. The list refreshes the independent badge and reloads Inbox, Archive and Work on the next visible snapshot. The matching WSS retirement path captures its callback before the old reader is cleared.
* Use the existing v2 channel. Re-resolve membership on reconnect, make a fresh subscription, discard stale cursors, reconcile history by canonical message ID and never derive a live watermark from firstVisibleSequence. Rejoin requires a fresh accepted invitation. Disband, invitation cancellation and Message Requests remain disabled.

## Executable observations

Release [GROUP candidate](https://github.com/datcaq/NEXA-Chat/releases/tag/untagged-bd4c4211e57f10175827).

* ZIP SHA-256 `6f407e06ef96d7d3811d1be3e2b5d80ae51dc64300fe76dad428d610fc10a9b0`
* JAR SHA-256 `87c2aeb0853920ee28305ad8ec6110180967a2baa180973c619fa455035f9b9c`

The launcher hit a subnet overlap. Only the generated Compose subnets were remapped to 10.239.233.0/27 and 10.239.233.32/27. The stock ports, JAR, serving profile and bootstrap were retained. All three mounted hashes matched. One PostgreSQL 16.16 instance served both nodes. The official host lifecycle.py probe passed. H06 measured 484 ms for Leave and 1766 ms for Remove. Its G14 sends and subscribes on 36445.

Android instrumentation ran two independently authenticated clients in one Medium_Phone AVD, without management UI. Direct 10.0.2.2 TCP timed out. The successful connection used adb reverse on 36444 and 36445 with the generated public CA and normal TLS hostname checks for 127.0.0.1.

The explicit test requires AndroidJUnitRunner argument `tv2GroupCandidate=true`. For adb reverse also pass `tv2AdbReverse=true`. Supply a one-use private target-app cache file named `group-input` only on a disposable emulator. It contains the verified release digest as `release`, public PEM as `ca`, and disposable login request objects `a` and `b` from the local bootstrap. Transfer through private stdin to run-as, never command arguments, shared storage or source. The test removes the file on read. A and B must already be friends. Use new rooms on each test. The normal fixture run skips this opt-in test.

| Device observation | Outcome |
|---|---|
| Owner leave before transfer, non-owner removal | PASS, 409 OWNER_TRANSFER_REQUIRED and 403 |
| H06 Leave and Remove via 36444, subscription on 36445 | PASS, 352 ms and 703 ms respectively |
| Unrelated room on same socket generation | PASS, received LIVE after first room retired |
| Fresh invitation and new period, denied stale leave/remove, invalid cursor | PASS, 404 and 400 INVALID_CURSOR followed by empty fresh history |
| Old archive/work excluded and null global unread | PASS |
| G14 sender and subscriber on 36445 | PASS, 201 ACK, first LIVE and one HISTORY row share messageId, replay 200 |
| Transfer, exact replay, conflicting replay, former owner leave | PASS, 204, 204, 409 TRANSFER_CONFLICT, 204 |
| G14 sender 36444 and subscriber 36445 | FAIL, POST 201 and matching history on replica, no group.message.live in eight seconds |

## TV3 reproduction

Add `tv2CrossNode=true` to the explicit test. This changes the first post-rejoin send to the app node. The replica sees the persisted row. Its active subscription does not get the LIVE frame within the test window. This is distinct from H06 revalidation. In the pinned [DirectWebSocketGateway](https://github.com/datcaq/NEXA-Chat/blob/5f5d02c169aa96ca4ef030a352cb2dc4a91f17d4/backend/src/main/java/com/nexa/chat/backend/messaging/DirectWebSocketGateway.java#L492), fanoutGroup iterates the local connection map. Cross-JVM publication needs TV3 confirmation or a documented routing constraint. No synthetic LIVE, extra socket or periodic history polling was introduced.
