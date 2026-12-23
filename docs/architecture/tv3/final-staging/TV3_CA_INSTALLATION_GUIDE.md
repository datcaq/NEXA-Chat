# TV3 CA INSTALLATION GUIDE

TV3 supplies only %LOCALAPPDATA%/nexa-tv3-closure-df54be8322/tv3-ca.crt (DER). Compare Get-FileHash -Algorithm SHA256 against [certificate report](TV3_TLS_CERTIFICATE_REPORT.md) independently. On each disposable Android device open Security → Encryption & credentials → Install a certificate → CA certificate. Select the verified public file. Confirm the staging build trusts this anchor. If user CAs are excluded, ask TV1 for the approved debug trust configuration. Never disable validation.

After Private LAN approval test JWKS, login and READY on both phones with identical origin. Record package, APK hash, OS, UTC and result. Remove test CA after acceptance.
