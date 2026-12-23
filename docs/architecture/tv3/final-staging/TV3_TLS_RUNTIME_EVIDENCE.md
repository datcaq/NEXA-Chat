# TV3 TLS RUNTIME EVIDENCE

[Certificate details](TV3_TLS_CERTIFICATE_REPORT.md). Host Python SSL client with explicit CA, socket pair through docker exec -i proxy nc 127.0.0.1 443. TLS 1.2 and 1.3 verified nexa-stage.test and matching leaf digest. TLS 1.3 also verified 192.168.1.17 via same relay. Caddy forwarded real HTTPS and WSS. sessions.log and post.log exit 0. No independent network or device proof.
