# Isolated ICE evaluation
TurnLease is internal only. Caller must provide a current membership, session and call admission plus rate budget in one gate. Supply trusted stun and turns URIs, a fresh server secret and a short TTL. No browser credential endpoint exists. Relay leases remain valid until expiry. No public listener is authorized.

For an isolated coturn test use a private Docker network, no host port publishing, and a private CA for the relay DNS name. Mount the secret and certificate separately. Enable use-auth-secret, a dedicated realm, TLS and per-user and global allocation limits. Deny peer routes to administration and metadata services. Run two disposable clients on separate network segments. Check host and reflexive candidate pairs first, then require relay-only, verify bidirectional packet counters and reject expired credentials. Run python e/ice_probe.py PATH_TO_AIOICE_LIBS with a separate aioice 0.10.1 installation, Docker and OpenSSL. Two peers share one isolated client container. A separate coturn 4.6.3 container receives TLS relay traffic. The probe uses disposable TURN REST credentials generated independently of the Java issuer. No Android, SFU or media acceptance.

DIRECT P2P sends one stream per peer and requires TURN when NAT prevents traversal. A mesh of n participants needs n-1 outgoing copies per endpoint and n(n-1) directed streams. An SFU cuts client uplink to one publisher stream plus simulcast layers. Budget server egress by subscribed bitrates and call minutes, TURN relay share, regional traffic prices, CPU for packet processing, monitoring and certificates. Evaluate LiveKit for Android SDK and managed rooms once room-token binding, endpoint revocation and hosting are approved. Keep SDP/ICE private and decouple transport from membership decisions.

## Local media experiments

Use Docker with Linux containers and OpenSSL. From the repository or extracted ZIP root, install only disposable test dependencies in a new absolute directory outside source. No microphone or camera is accessed.

```powershell
$deps=Join-Path ([IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString())
docker run --rm -v "${deps}:/deps" python:3.12-slim pip install --no-cache-dir --only-binary=:all: --target /deps aiortc==1.14.0 aioice==0.10.1 cryptography==45.0.7 pyopenssl==25.1.0
python docs/architecture/tv3/package2/e/webrtc_probe.py $deps
python docs/architecture/tv3/package2/e/sfu_probe.py
```

WebRTC uses two synthetic peers with in-process offer/answer, decoded audio and video, followed by explicit client track and connection closure. The relay checks nominated ICE pairs. The LiveKit experiment runs a separate internal network, local Caddy TLS, ephemeral API credentials and two simulated subscribers. Inspect the summary for 4/4 tracks and zero errors. This does not verify participant binding to NEXA. P2P shutdown requires client cooperation. Production SFU needs scoped server-issued admission, server-side participant removal, TURN limits, restart and reconnect tests before any activation.
