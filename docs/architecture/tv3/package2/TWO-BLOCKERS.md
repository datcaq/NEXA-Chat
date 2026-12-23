# TV3 Package 2 backend candidate

**BACKEND_BLOCKERS_CLOSED_ANDROID_ACCEPTANCE_PENDING**

Tested Git HEAD f5160a192a858a7872539ad69ca526bd8dc622c1. The publication commit changes evidence only. The original diagnostic release and files embedded in its ZIP are historical. Use the external two-blocker-results.json and SHA256SUMS.txt attached to this candidate.

The portable archive was assembled at c91f1a4fc7a42a3b172d453d9ef3e749d951e7b3. Only the two handoff files changed between that revision and the tested HEAD. The pinned backend binary is unchanged. All entries of each of three Maven JARs matched the portable JAR by name and decompressed bytes. The distributed file hashes are:

- retest.zip `bfab97a300d98ac0dc0db57de0a58fb3db5fd548220eb371885f6cc75725a445`
- nexa-tv3-v4.jar `7665a78d358f85970e52aa0223a73d1f889f6126434960bf71b840113204f9cb`

## Evidence scope

Three independent offline Maven clean verify runs on PostgreSQL 16.16 returned 420/420 each, exit 0. All 1260 Surefire cases passed with zero failures, errors or skips. Ten isolated projects each ran both probes in order. All 185 local evidence hashes matched. The external JSON contains hashes and sanitized results only.

Windows Time was enabled and resynchronized. Six sets of 48 PostgreSQL samples before, during and after regression produced zero reversals and zero reported issues. Windows still reported **not synchronized**. This evidence covers the measurement window only. Repeat clock checks on every acceptance host.

- Message Requests 10/10. The default fixture only opts B into discovery. DISCOVER precedes conflict and filters refetch. A/B and C/B both yielded concealed 404, visible reverse 409 after opt-in, then blocked 404. Pending and stale revision checks preserved. The failing Android database snapshot was unavailable.
- PHONE retirement 10/10. A 15-second session poll could exceed Android's 12.5-second budget. App and replica now poll every 3 seconds. Legacy remains 15. Both sessions closed with 1008 on all ten runs. Python observed 20 closes in 868–3772 ms, mean 2022.05 ms, with a shared deadline from the successful confirm response. Sequential observation times are upper bounds. Android callback timing remains unverified.

## TV2 independent acceptance

Verify SHA256SUMS.txt and extract the attached ZIP into a new directory. Keep its internal SHA256SUMS intact. Do not overlay scripts. Use a private Docker Desktop lab with PowerShell 7, Python, PyYAML, cryptography and websocket-client. From the extraction root run the following in a fresh shell. Use a new lab per repetition and stop only its own directory.

~~~powershell
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$p = 'docs/architecture/tv3/package2'
$rt = Join-Path $env:TEMP ('p2-' + [guid]::NewGuid())
foreach ($flag in 'CALL','ACCOUNT','SFU','TURN','RECONNECT') { Set-Item "env:NEXA_LOCAL_${flag}_PROBE" 1 }
python "$p/clock_preflight.py" "$rt-before.json"
./launch.ps1 -Package2 -Directory $rt
try {
    python "$p/a/visibility.py" $rt
    python "$p/clock_preflight.py" "$rt-mid.json"
    python "$p/b/proof_runner.py" $rt retirement
} finally {
    ./launch.ps1 -Stop -Directory $rt
}
python "$p/clock_preflight.py" "$rt-after.json"
~~~

For Android use separate pristine fixtures, never the mutated probe accounts. Retain the hidden control and explicitly opt both peers into discovery for the 409 case. Verify INCOMING/OUTGOING refetch after reconnect, accept/reject and stale revision. Confirm PHONE on both nodes with multiple sessions. Record monotonic callback timing and socket identity under the unchanged 12.5 s limit. Verify stale refresh, reconnect, generation replay, concurrent delivery fencing, QR and proof invalidation, restart and new-number login. Check native media independently on the exact pin. Return Android HEAD, APK hashes, clock gates and sanitized outcomes. No Combined Acceptance, public activation or production rollout.
