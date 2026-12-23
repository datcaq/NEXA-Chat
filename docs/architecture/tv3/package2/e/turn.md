# Opt-in portable TURN

Use a new isolated Package 2 directory. Enable NEXA_LOCAL_CALL_PROBE=1 and NEXA_LOCAL_TURN_PROBE=1 before launching. Requires free loopback UDP 3478 and TCP 5349, Docker subnet 10.239.218.64/28, and coturn/coturn 4.6.3 pinned by digest. The launcher creates a fresh private CA, certificate and per-run HMAC key. Keep the entire run directory private. Use the normal launcher shutdown with the exact run directory.

The two Android emulators must share this one host. Use the existing authenticated subscription and lease endpoint. The returned STUN and TURNS IP is the Android Emulator host alias 10.0.2.2. Validate the run's CA with the native ICE client, use TURN over TCP, never disable TLS validation. Both peers require relay-only ICE because the sole permitted peer IP is this server's private allocation interface. No external peer routing, LAN forwarding or public ingress. No device or cross-NAT acceptance is implied.

Install the Linux SDK into a fresh directory as in ICE.md. Run from extracted root after provisioning A/B, before blocking.

```powershell
python docs/architecture/tv3/package2/e/turn.py $rt $deps
```

The probe obtains two leases from separate JVMs and restarts only the disposable TURN service. It verifies the emulator TLS SAN from Windows. Inside Docker the same service is reached through its private DNS alias nexa-stage.test under the same CA. Two synthetic peers use aiortc locally with separate ICE transports and exchange SDP in memory. This does not test Android signaling. The media container receives only the two leases via stdin and the public CA, never the TURN signing key.

Existing 5-second issuance gate, two allocations per username, twelve total, 1.5 MB/s per session, 12 MB/s aggregate. Revocation terminates future lease authority but does not withdraw issued credentials. Credential expiration controls fresh allocations. Existing authenticated allocations can outlive it even with a 90-second maximum allocation interval because clients may refresh. No guarantee of immediate relay cutoff. Measure fresh allocation and inbound RTP separately. The standalone Docker probe initially accepted an allocation after a nominal expiry+2 second wait. In another run a fresh allocation was rejected at observed expiry+9.07 seconds while an existing stream received 80 RTP packets in the next second. These runs used synthetic credentials. Host/container wall clocks have diverged. Exact expiration boundary unresolved. Do not infer a cause for the earlier HTTP 404 from these observations.

### Renewal diagnostics

A captured renewal stayed at ACCEPTED revision 2 on the same subscription and session. Immediately after the lease write, PostgreSQL returned 14:02:17.845669 UTC against a stored 14:02:22.728173. At the retry it reported 14:02:24.625291 and the same row xmin. Only 1.897118 database seconds had elapsed. This explains the reproduced throttle denial. It does not establish the cause of every historical 404.

A bounded JVM hint is issued after transaction completion for the exact call and binding. Only a caller at least five monotonic seconds past issuance can use the hint once. The handler may wait outside all locks for a maximum computed deficit of five seconds plus one millisecond rounding. It rechecks the live socket, session, subscription epoch, both participants and the original PostgreSQL predicate. There is no local allow path. Missing, stale or evicted hints, replica changes, larger clock jumps and concurrent attempts retain fail-closed behavior. Budget for a delayed renewal and reacquire authorization after reconnect.

e/clock.py simulates the time difference by changing only a private test row. e/bridge.py sends real relay-only SDP through /realtime before and after both sockets are replaced. Its Linux SDK peers generate synthetic media. No microphones or cameras are used.
