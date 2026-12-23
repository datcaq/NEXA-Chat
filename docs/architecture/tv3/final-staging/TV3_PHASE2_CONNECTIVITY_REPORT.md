# TV3 PHASE2 CONNECTIVITY REPORT

NETWORK_BLOCKED. Target https://192.168.1.17:19443 and wss://192.168.1.17:19443/realtime. Caddy listens on container 443. Docker reports no published port and Get-NetTCPConnection shows zero host listeners. Two-second TCP probes to loopback and Wi-Fi on 19443 and proxy bridge on 443 timed out. These results cannot attribute a firewall drop or TLS failure. Existing rule allows Private 192.168.1.0/24 only. No profile or rule edits.

After owner confirms trusted Private LAN and authorizes binding, inspect compose.lan.yaml and protected closure settings, publish only 192.168.1.17:19443 to proxy 443 with the existing Compose overlays and no dependencies. Check docker port, listener and effective Private rule. Revert proxy mapping if exposure exceeds that interface. From another LAN machine use the public CA and verify JWKS 200, anonymous /api/v1/users/me 401 and authenticated WSS READY. No shared endpoint until both phones pass.
