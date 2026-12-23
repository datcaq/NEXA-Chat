# TV3 TLS CERTIFICATE REPORT

Target https://192.168.1.17:19443 and wss://192.168.1.17:19443/realtime. DNS SAN nexa-stage.test and IP SAN 192.168.1.17. Leaf CN nexa-stage.test signed by self-issued CN NEXA TV3 Closure CA. Both SHA256 with RSA, valid 2026-12-15 03:28:47 through 2026-12-22 03:28:47 UTC. CA signs certificates and CRLs. Leaf EKU serverAuth, no separate KU extension.

- DER CA SHA-256 8e39e0fb9bd9aac463bc6c401a33406c7f731694a59495810e3cc9a8fadc09bc
- Leaf SHA-256 fdf5ee3342f75a504566523575c7da57494608193b89ea160f97c3a6fc448786

Direct signature checks and explicit CA trust succeeded. Python default root set lacks CA. Independent and Android trust pending. Rotate CA and leaf together before expiry under approval. Keep keys private, distribute new public trust and fingerprints first, switch proxy only after device validation and retain valid previous pair for rollback.
