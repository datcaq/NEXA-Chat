# Package 2 • PARTIAL • isolated only

Backend c94ebffd7410a6802ff9b5b7c7866e4d87bc0e3c. Use results.json for the tested backend tree and binary identity, closure-evidence.json for this run. Prior reports in the archive are historical. No public activation or REST/OpenAPI/WSS schema change.

## PHONE

TV2 evidence ZIP 3e94c448 matched. Both ports closed 1011 with GROUP. TV3 independently reproduced RESET 1008 then subscribed PHONE 1011 on 7665a78d. The live timeline reads InboxHost scopes through PersistentDirectRestPolicy.requireCurrentSession. Its typed DirectMessagingService.Rejected escaped the REST mapper and reached the generic drain error path. Only UNAUTHENTICATED now closes 1008. Other rejected failures and internal errors retain 1011. No authorization change.

First fixed probe observed both 1008 but failed at deletion grace because the test actor owned groups. Disband only those groups via authorized API after observing both closes. Ten fresh paired runs 5–14 alternated confirm nodes with GROUP on both sockets, 20 closes in 1316–2925 ms. No substitute REST signals. Concurrent PHONE vs SEND and Android callbacks still require independent confirmation.

## TURN

The original Android 404 lacks DB decision timing. The isolated reproduction confirms a legitimate early 404 even on current bindings. A new connection does not renew the per-participant five-second budget. In run 8 caller lease age was 4.000449 to 4.554281 seconds around denial. Route xmin 1094, current channel, subscription, lineage, active session and ACCEPTED call persisted. Same binding issued successfully after five seconds. 15 early denials in ten completed runs. No TURN ACL change. TV2 should preserve lease timing across generation changes, await both peers' recovery and honor the five-second interval using elapsed time. Never retry blindly after concealed denial.

Run e/reconnect_lease.py with lab directory and Linux RTC SDK path. This exercises signaling only. Linux bridge proxy recovery decoded both directions with relay/relay in runs 1 and 3. Runs 2 and 4 timed out before interruption. TV2 prior native 1/2 is not evidence on this JAR. Update the Android instrumentation release pin to results.json sha256, verify both APK hashes and run three consecutive native forced-relay recoveries. Never send the old hash for the new binary. Normal APK digest is reported only, not independently verified.

## Limits

420/420 x3, PostgreSQL 16.16. Clock reversals before completion and at postflight prevent certification despite successful later samples. Subsequent probes diagnostic only. Repeat on trusted clock. Use fresh isolated launcher with Package2 and existing private flags. Run b/proof_runner.py with lab directory and group or group-reverse, one fresh lab each. No real SMS. Confirm stale access, refresh, reconnect, post-retirement delivery and concurrent termination on both nodes. No Combined Acceptance.

Mixed DIRECT/GROUP and DIRECT-only PHONE passed with closes 1065/1831 ms. Old refresh, generations and WSS reconnect denied. Final packaging includes the updated test scripts. Runtime exercised outside Git using the trial ZIP and current probes.
