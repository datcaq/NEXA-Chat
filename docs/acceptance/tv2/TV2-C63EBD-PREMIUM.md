# Android serving acceptance for c63ebdf0

The delivery commit is based directly on TV1 Submission Freeze 3f336e5b7e775e9315b9dc39f4ce11fbb475a490. Its history already includes TV2 6be9974e2190d798a8fed59c7e9f8c96ab2abfec through 36eae95080bf1538d49c52358b07af84d76bc0f1. The earlier TV2 tip was two commits behind and zero ahead. The common test file retains TV1's tv1Receipts mode. No merge resolution is required at this baseline.

For the authorized integrator, fetch origin codex/tv2-submission-premium-three and verify the parent before fast-forwarding the integration branch. If the target advances, inspect git merge-tree --write-tree HEAD FETCH_HEAD first. Do not replay the earlier closure or replace TV1 files.

## Artifact

[TV3 portable release](https://github.com/datcaq/NEXA-Chat/releases/tag/tv3-scoped-serving-c63ebdf084)

- Published c63ebdf0848edf5b6f57ed71ade1bdab23850700 and tested 0b015b38eead8e6c86584104c1ed9b92d08044f1 have identical backend tree fd9d3e00c64872f89aa6e04104c9e7757a6bf711.
- tv3-serving-0b015b38.zip SHA-256 c0a76fdf5fc40215ac01035ffab8bc0f5e4855f7e6fa217b68fd4bb1981b7815. All 69 SHA256SUMS entries matched.
- nexa-tv3-v4.jar SHA-256 c618cbfee8350a0b0e76d1aa3f872f20c191aa93f259230a7898baa418c79edf matched app, replica and legacy before and after replica restart.
- launch.ps1 -Premium on one fresh PostgreSQL stack. Docker rejected an overlapping subnet. Only generated compose subnets changed from 10.239.218.x to 10.239.233.x before continuing compose up. Host provisioning verified three separate logins. TV3 vectors and portable results are backend evidence only.

## Android instrumentation

API 37 AVD with independently authenticated A/B clients and outsider C in one test process. Debug DeviceB and StageGroup enabled. PremiumWireTrial and StageDisposableLab false. Generated public CA and normal IP SAN verification over adb reverse 36443, 36444 and 36445. No production configuration or UI change.

Reuse GroupLifecycleExecutableTest with the private one-use group-input described in TV2-FDE563-ANDROID.md. Include credentials under c for the designated third disposable account. Never commit that file. Use setup once, then normal DIRECT and GROUP modes. For premium use tv2Mode=premium, tv2CrossNode=true and tv2Direct=false. For the TV1 receipt fixture use direct with tv1Receipts=true. Run receipts last because it logs out B and blocks the pair. Follow the replica restart handshake in the earlier document.

| Test | Android evidence |
| --- | --- |
| DIRECT 36444 to 36445 | message.live 237 ms then 735 ms after reconnect |
| DIRECT 36445 to 36444 | 551 ms then 763 ms |
| DIRECT 36445 local | 1120 ms then 773 ms |
| DIRECT controls | ACK replay, canonical messageId and sequence, one HISTORY row, stale generation 404, concurrent POST 201 and replay 200 |
| GROUP cross-node | G14 first LIVE matched history after fresh period. H06 leave 1482 ms and remove 1928 ms, stale period 404, invalid cursor and unrelated subscription preserved |
| Premium WSS | Exact 101 offer and echo on each client's existing socket, fresh subscriptions for both conversation types, timeline.live metadata matched REST ID and sequence before and after reconnect |
| Reaction | Six emojis and removal, replay, 409 conflict, outsider GET 404, DIRECT_VISIBLE peer changes at equal viewer revision, GROUP SELF_ONLY, validated retirement and invalidated cache |
| Authenticated legacy control | No activated Premium capabilities on 36443. An initial unauthenticated discovery got 401. The acceptance control uses an authenticated client. |
| TV1 receipt fixture | Scoped HISTORY and explicit recipient ACK on both DIRECT rounds with reconnect |

SUMMARY_CHANGED only invalidates. The serial host refetches visible rows with the existing authenticated client. A new admission gets a new binding. The serving adapter lives in debug sources and is exercised by instrumentation. It has no separate WebSocket, no production activation and no new TV1 menu. The TV1 receipt integration remains intact. Reply, GROUP MEDIA, Voice, Location and unified timeline stay disabled for this candidate. This run does not certify final APK visual behavior or physical multi-device operation.

Receipt on the same artifact passed UNKNOWN, duplicate recipient delivery with stable timestamp, DELIVERED, SEEN and read-before-delivery with no delivery timestamp. Scoped HISTORY agreed with GET initially, after reconnect and after restarting the replica. Logout returned 401. Block retired the subscription and concealed GET and scoped HISTORY with 404.

Focused JVM passed 85 tests. Additional device instrumentation passed 11 tests with zero failures or ignores. Debug APK, instrumentation APK and release Java compilation passed. Both disposable switches for lab and wire trial were false.
