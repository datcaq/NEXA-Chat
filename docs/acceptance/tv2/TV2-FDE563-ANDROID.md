# TV2 Android runtime closure

Parent TV1 a2a9d8a2545af18fcd7e8aeb57c781b4b941c968. This supersedes the DIRECT cross-node verdict in TV2-752325C3-ACCEPTANCE.md only for the release below.

[TV3 release](https://github.com/datcaq/NEXA-Chat/releases/tag/untagged-85aaf5ee38f1644478bd) published fde56317ff054e09a5b2524947c3c5842e2a2136, tested f392327813ed66b972b6f7124683699be32ab76b.

- ZIP SHA-256 bf2d8f1bf25219193ea0c8058c7c45cf35839ec94188fd08021ece0ccfdf1a64
- JAR SHA-256 e0d6e391b3feb9f47588c1a0c72c62271cb6d844e299367b4139e216a4e045b4 matched app, replica and legacy, including after replica restart.
- launch.ps1 -Receipts with fresh PostgreSQL. A Docker subnet collision required changing only generated compose networks from 10.239.218.x to 10.239.233.x. Use serving_probe.py --provision from the package root. No pre-authorized pair.
- API 37 AVD, two separate authenticated OkHttp clients in one instrumentation process, disposable CA, verified 127.0.0.1 via adb reverse. DeviceB and StageGroup debug flags enabled. PremiumWireTrial and StageDisposableLab false.

## Device results

GroupLifecycleExecutableTest uses the existing private one-use group-input. Set tv2GroupCandidate and tv2AdbReverse true. Run setup once with the designated fresh A/B pair. For DIRECT set tv2Direct true and use these arguments. Times below are observed message.live milliseconds in the first run, before and after recipient reconnect.

| tv2Mode | tv2CrossNode | Ports | LIVE ms |
| --- | --- | --- | --- |
| direct | false | 36445 to 36445 | 170 / 778 |
| direct | true | 36444 to 36445 | 632 / 772 |
| reverse | true | 36445 to 36444 | 1050 / 767 |

ACK replay, canonical ID and sequence, one HISTORY row, stale generation 404, two concurrent writes with 201 and exact 200 replay passed. HISTORY cannot satisfy the LIVE assertion.

With tv2Direct false run group twice, tv2CrossNode false then true. G14 local and cross-node first LIVE matched history. H06 Leave and Remove retired matching subscriptions. Rejoin changed period, old authority returned 404, stale history cursor returned INVALID_CURSOR and unrelated traffic continued.

Run receipts last with tv2Direct false and tv2CrossNode true. It blocks the pair. At the "Await replica restart" marker restart replica, wait for healthy services, reverify mounted hashes and CA, then use adb shell run-as com.nexa.chat.deviceb touch cache/resume-replica. Allow 300 seconds. The marker requires an external operator to perform the actual restart.

Both nodes advertised read-receipt.v1. Sender GET and scoped HISTORY agreed on delivery and read timestamps across reconnect and replica restart. Read before delivery left deliveredAt null. Duplicate ACK preserved timestamp. Wrong party 404, logout 401, block retirement and concealed GET/HISTORY 404 passed. The fixture spaces reads after an initial 429. Missing and false capability were verified on JVM.

This is protocol evidence on Android, not final UI acceptance. The only app change is the debug GROUP digest. Integrate this commit on the stated TV1 parent and keep production flags off.

Final checks passed 70 focused JVM tests and 11 additional Android lifecycle, close and viewport tests. Debug assembly and release Java compilation passed. Repeated all three DIRECT and both GROUP scenarios on a second fresh stack after tightening per-ID duplicate assertions. An extra setup attempt using the third fixture account returned 404 on friend request creation. No grant was assumed. Use the documented A/B pair on a fresh database.
