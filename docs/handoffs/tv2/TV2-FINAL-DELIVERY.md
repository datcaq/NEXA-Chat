# TV2 final Android transport handoff

## Integrate into TV1

TV2 parent 16df366e3b9bdccdcd1aa3aa8be7824b9a9a6125. TV1 tested 54f36e63370644f9895ed0a693b4533a670cb363. Shared ancestor 2c14d7cdc24edccf0f83a5a954e81fdecf066667.
Fetch codex/tv2-final-delivery and verify its SHA against the delivery message. Integrate that whole branch once into a TV1 integration worktree. Picking the tip alone would omit GROUP retirement and P2 fixtures. Git merge-tree on these sources had no conflict. A separate exported tree was compiled and tested without updating either TV1 or main. No APK was published.

Keep TV1's GROUP history refresh after ACK together with TV2's subscription retirement refresh. Preserve the existing foreground socket. Bind Archive availability to snapshotReady(), independent of unreadRequests(). An Archive-only PreferenceSource leaves Requests unread unknown. Display zero only from a complete authorized Requests snapshot. Revalidate call admission after synchronous CONNECTING observers before starting WebRTC.

## Runtime gates

* Candidate HTTPS with authenticated discovery and current authority only. Preserve legacy DIRECT/GROUP, public Inbox, read-cursor.v1, chat-archive.v1, work-classification.v1, global-unread.v1, session-management.v1 and password-change.v1. DIRECT attachment transfer uses its existing authorization and checksum checks.
* GROUP management requires disposable release verification and fresh membership authority. No guessed registry key. See TV2-V4-GROUP-LIFECYCLE.md. Cross-node G14 remains open from the earlier failed AVD probe on the same JAR. The app POST returned 201 and replica HISTORY matched but LIVE was missing after eight seconds. No corrected release, no client workaround.
* TV1 RequestPolicy now supplies 30-day expiry, seven-day cooldown and DECLINED presentation for REJECTED. Supersedes the older TV1 availability note in TV2-P2-MESSAGE-REQUESTS.md. No executable request schema, capability, badge source or ACCEPT consent issuance contract. Never infer a grant from PENDING.
* See TV2-P2-PREMIUM.md for isolated lab routes. Public Reply, Reaction, receipt, advanced GROUP MEDIA, Voice and Location remain disabled. No approved serving gates or full transport binding. read-receipt.v1 is false. Preserve per-send location consent, scoped voice playback and GROUP SELF_ONLY. No production Premium WSS or unified timeline.
* Calling stays disabled without executable signaling, negotiated admission and authorized ICE infrastructure. Local SDP and simulated signaling do not establish a real call. No production activation.

## Verification

TV3 source 5f5d02c169aa96ca4ef030a352cb2dc4a91f17d4 and tested 2211c9f0255072221b23854fdac0a149b74e7f4f. [Release](https://github.com/datcaq/NEXA-Chat/releases/tag/tv3-group-lifecycle-2211c9f025).
ZIP SHA-256 6f407e06ef96d7d3811d1be3e2b5d80ae51dc64300fe76dad428d610fc10a9b0.
JAR SHA-256 87c2aeb0853920ee28305ad8ec6110180967a2baa180973c619fa455035f9b9c, verified on app, replica and legacy. Serving profile, PostgreSQL 16.16, loopback 36443 to 36445, isolated CA and verified 127.0.0.1 SAN. Changed generated private subnet from 10.239.218 to 10.239.233 due to overlap. Sequential disposable stacks, each with one shared DB. No communication between stacks.

* TV2 focused 39 tests, two failures before fixes, 39 passed after. Full JVM 768 passed with zero failures or skips. Release Java compile and debug APK builds passed.
* Exported TV1 plus TV2 tree with device B, stage GROUP and disposable lab debug flags. Release Java compile and debug builds passed. Focused JVM 87 passed. Medium_Phone AVD 41 passed, zero failures or skips across 11 suites including native local WebRTC, rotation, GROUP, messaging lifecycle, Requests and unread. These are integration tests, not final UI sign-off.
* Separate TV2 executable instrumentation on one AVD with two clients via adb reverse. Initial invitation returned 404 before friendship. After authenticated Request and Accept the test passed. H06 Leave 1480 ms and Remove 892 ms across nodes, unrelated room retained, G14 same-node ACK/LIVE/HISTORY after rejoin. No live Android DIRECT, Premium or calling claim.
* Host Python probes against Java, separate from Android. The non-discoverable outsider C returned 404 on friend request. A fresh disposable fixture with discoverable B exercised DIRECT both ways. No identity fallback in Android. Sanitized host checkpoints follow.


    PASS create, invite, reject, accept, details, list, duplicate 409 and OWNER protections
    PASS reconnect denied 2026-12-19T12:45:50.477628+00:00
    PASS retired period LEFT duplicate 204, stale REST 404
    PASS G14 new period, gap hidden, first LIVE and single history row 6
    PASS reconnect denied 2026-12-19T12:45:54.481920+00:00
    PASS retired period REMOVED duplicate 204, stale REST 404
    PASS transfer retry, conflict and reverse ownership
    PASS fresh A/B derived disclosure and history without policy seed
    PASS real HTTPS A/B/C, WSS v2, timestamp, preview
    PASS two-node first observed prefix
    PASS UNREAD=1 and v3.1 projection
    PASS restart and cross-instance REST reconciliation SUMMARY_CHANGED|3
    PASS privileged paths denied
    PASS credential-bound operator metrics on both replicas
    PASS avatar boundary, decoding and version rollback
    PASS avatar privacy and profile
    PASS DIRECT owner budget across replicas, 201/429 and 200 replay
    PASS DIRECT attachment-only identity and complete download 9000016
    PASS DIRECT block, concealment and stopped download
    PASS shared limiter recovery, logout and session revocation
    PASS internal readiness 204 503 204
    PASS sessions GET and remote selection
    PASS work-classification two sessions, replay, stale revision, restore, global unread
    PASS archive two sessions, replay, stale revision, restore, global unread
    PASS remote session DELETE 204, retired 401, owner 200
    PASS fresh pair consent and bilateral DIRECT OPEN
    PASS WSS ACK LIVE replay and single replica HISTORY row
    PASS reconnect generation, stale subscription 404, reverse LIVE and replica HISTORY
    PASS password change 204 revoked both disposable sessions and isolated account A
