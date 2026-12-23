# TV3 P0-00 shared LAN topology verification

**Final P0 classification `BLOCKED` for TV2 peer access.** The topology verdict is `INSUFFICIENT EVIDENCE` for a shared LAN. Peer connectivity failed in both directions. The two laptops were observed on different Wi-Fi SSIDs and BSSIDs while using the same IPv4 prefix and gateway address. This establishes different Wi-Fi attachments. It leaves the Layer 2 relationship and the reason traffic cannot pass between the laptops unresolved.

TV3 checked the staging laptop on 2026-12-07, with the initial captures at 06:58:48 UTC (13:58:48 ICT). The TV2 column contains the evidence supplied with the task. TV2's capture time was unavailable.

At 16:26:58 UTC on the same day, TV3 rechecked the laptop. The Wi-Fi attachment and IP still matched the TV3 column, all three staging containers reported healthy, the original public CA was within its validity period, and ADB listed zero devices. The Final P0 branch publishes this read-only evidence without changing the live LAN or staging configuration. The exact published HEAD and backend test totals are in the [Final P0 handoff](TV3_FINAL_P0_HANDOFF.md).

## Baseline and network comparison

| Item | Value |
| --- | --- |
| Repository and branch | `datcaq/NEXA-Chat`, `integration/tv3-day7-lan-https-wss` |
| Verified local HEAD | `4a042d46cd971e81587b8da54b7fc4f1778d2abf` |
| Approved backend source | `99456395b5a502b816294b1d9eeacb0303b9e62b` |
| Running JAR SHA-256 | `a147894d5f3265450926c3ba5f2e7fde1c3a7194a78e0140fdeded2c30326929` |
| Staging endpoints | `https://192.168.1.17:18443`, `wss://192.168.1.17:18443/realtime` |

| Field | TV2 supplied | TV3 observed |
| --- | --- | --- |
| Adapter | Wi-Fi | Wi-Fi, Killer Wi-Fi 6 AX1650i, connected and Up |
| IPv4 / prefix | `192.168.1.7/24` | `192.168.1.17/24` |
| Network and gateway | `192.168.1.0/24`, `192.168.1.1` | `192.168.1.0/24`, `192.168.1.1` |
| SSID | `4 anh tai 5G` | `FPT Telecom-D5F2 - G` |
| BSSID | `b8:29:03:04:6e:59` | `22:be:b4:9a:d5:f3` |
| Selected interface index | `4` | `12` |
| IPv4 interface metric | Unavailable | `30`, automatic metric enabled |
| Windows profile | Unavailable | Private |
| DNS on Wi-Fi | Unavailable | IPv4 `127.0.2.2`, `127.0.2.3`. No IPv6 DNS servers listed. |

TV3's selected route to `192.168.1.7` was the on-link `192.168.1.0/24` route with next hop `0.0.0.0`, route metric `256` and source `192.168.1.17` on Wi-Fi interface 12. The Wi-Fi default route used `192.168.1.1` with route metric `0`.

## Reachability

| Direction | Interface and time | Result |
| --- | --- | --- |
| TV3 `192.168.1.17` → TV2 `192.168.1.7` | Wi-Fi 12, 06:58:48 UTC capture | Three IPv4 echo attempts. Two timed out and one returned `Destination host unreachable` from TV3's own `192.168.1.17`. Zero replies came from TV2. Windows counted the local ICMP error as one received packet and returned exit 0. Neighbor state changed from `Unreachable` to `Incomplete`. |
| TV2 `192.168.1.7` → TV3 `192.168.1.17` | Wi-Fi 4, supplied capture without timestamp | Ping returned `DestinationHostUnreachable`. ARP was `Incomplete`. TCP `18443` failed in that capture. |
| TV3 → gateway `192.168.1.1` | Wi-Fi 12, 06:59:16 UTC capture | Two replies from the gateway, 8 ms and 2 ms. |
| TV2 → gateway `192.168.1.1` | Wi-Fi 4, supplied capture without timestamp | PASS. |

The matching IPv4 ranges could belong to a common bridged network or to different networks reusing the same addresses. The captured ARP failures show that neither laptop reached the other at its reported address. They cannot identify guest Wi-Fi, VLAN separation, AP isolation, or whether TV2's earlier network attachment was still active during the TV3 check. Topology classification remains `INSUFFICIENT_EVIDENCE`.

## Staging service

- Compose reported `nexa-day7-android-local` running three services. Caddy `proxy`, backend `app` and PostgreSQL's container health checks all reported healthy. PostgreSQL was observed through Docker status only.
- Windows showed TCP listeners on `127.0.0.1:18443` and `192.168.1.17:18443`. The Caddy container maps both to port 443 and maps HTTP 80 to `127.0.0.1:18080`. The app and database have no published host ports.
- TCP succeeded from TV3 to both HTTPS listeners. At 06:59:49 UTC, certificate-verified HTTPS on the LAN IP returned `200` for `/.well-known/jwks.json` and `401` for an anonymous WebSocket upgrade to `/realtime`. This was a host-local check via the LAN address. TV2's peer TCP result remains failed.
- The existing Windows inbound rule is enabled for Private, TCP 18443, local address `192.168.1.17/32` and remote subnet `192.168.1.0/24`. Edge traversal is disabled.

## Original CA and served certificate

The original public `NEXA-Day7-Disposable-CA.cer` exists and its SHA-256 matches the pinned handoff. At 06:58:48 UTC on 2026-12-07 it was within its validity window. OpenSSL reported critical `CA:TRUE` and critical Key Usage `Certificate Sign, CRL Sign`. TLS 1.3 verified the live chain and the exact DNS or IP identity on each listener.

| Certificate | SHA-256 | UTC validity |
| --- | --- | --- |
| `CN=NEXA Day 7 Disposable CA` | `f62f67cc9c4cf93654190e44dcb09cc5d6918189acd96a762dae015fd4462bd7` | 2026-12-06 15:33:52 to 2026-12-08 15:33:52 |
| Caddy leaf, SAN `DNS:nexa-stage.test`, `IP:192.168.1.17` | `3a5683fcdddde77580393af029a309d73675bac3bc20d79928e921fe8d26eb77` | 2026-12-06 16:24:09 to 2026-12-08 16:24:09 |

Preserve the current CA. Rotation is unnecessary for this preflight. A staging run extending past effective chain expiry at **22:33:52 ICT on 2026-12-08** will need separately approved certificate renewal.

## Next action and owners

1. **TV2 and TV3** agree on one trusted Wi-Fi and confirm the SSID and BSSID at the same time. Prefer verifying on the same access point first. Record both current IPv4 addresses and selected routes, then capture peer ping and neighbor state in both directions. TV2 repeats `Test-NetConnection 192.168.1.17 -Port 18443` if TV3 retains that IP. Timing and an IP refresh matter because the supplied TV2 snapshot has no timestamp.
2. **Network owner** checks AP client isolation, guest settings and VLAN/bridge membership if peer ARP still fails with both devices confirmed on the expected trusted Wi-Fi. **TV3** keeps infrastructure recovery gated on review of this report.
3. **TV1** uses the existing public CA and starts Android verification after TV2 demonstrates peer TCP and certificate-verified HTTPS. The read-only preflight kept infrastructure, the database, certificates and the executable in their existing state.
