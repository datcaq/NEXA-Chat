# Security boundaries

Tested revision `9d97a8257c8cf8cf71de992546a21de58e160454`.

No backend change to R08, session checks, membership fences, visibility or production switches. Candidate rejects redirects, disables HTTP cache, limits each call to ten seconds and never falls back to v1. It depends on the owner for a trusted matching socket and scoped HTTP credentials. Timeout, hostile origin, real logout and delivery races require end-to-end acceptance. No production registration.

Debug loopback cleartext is limited to 127.0.0.1 without subdomains. Optional user CA trust remains debug-only. Release AUTH_BASE_URL is empty and requires an approved HTTPS origin before use.
