# Avatar boundary

No failing handset multipart trace. The serving candidate already opts into servlet multipart with 3 MiB per file and 4 MiB per request. The app validates 2 MiB raw and normalized bytes and dimensions up to 4096 per axis. Keep the tighter application guard. Other launch profiles may disable multipart. A transport body includes delimiters and field headers.

Initial local HTTPS through Caddy accepted JPEG and PNG including 2097151 and 2097152 bytes. At 2097153 bytes the request was 2097321 bytes, below both servlet ceilings. This 413 is explained by application validation. Wrong media returned 415, damaged input 422 and stale version 409. No production limit increased.

For an unexpected 413 below the limit TV1 should provide encoded byte count, multipart length, dimensions, MIME, field names and redacted correlation ID. Compare edge access status with application handling and effective profile before changing the proxy. Oversized total requests and actual APK compression remain separate checks.
