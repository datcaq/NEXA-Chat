# Multipart diagnosis

TV1 reported APK 2b8f27ec4fb299ec4d2df0c5a501055f7588cfeacde655451199350111ba98ed at 5ebb10c90a108dfb97f8a71db81cc111fa4eec4a. Archive unavailable in project and Downloads. Original device bytes, request IDs, exception trace and old handset target digest remain unverified. No private image was used.

On the previous release 86aca0d0, isolated HTTPS through Caddy reproduced 413 with servlet multipart disabled on 35443 and 200 enabled on 35444. Synthetic image/png parts 324 and 788575 bytes produced 496 and 788747 byte multipart/form-data requests using boundary tv3 at 64×64 and 512×512. Same artifact in both profiles. The old UserApi treated any IllegalStateException during getParts as size overflow.

Tested source 725bf6fcabc647a23e10e038d011d26f23cd6560 · backend 88bda9396c609cfbc0f129ea76599b6bc4745603 · JAR nexa-tv3-725bf6f.jar · SHA-256 2a3f13ac69724b7bf93966e1412fbd77451e1201fd623bba6b5760a9088b3f10

Serving launcher sets enabled=true, resolve-lazily=true, file limit 3 MiB, request limit 4 MiB. Application accepts JPEG/PNG to 2 MiB before and after normalization, dimensions at most 4096 per axis. Existing global defaults untouched. Verified size errors return 413, unsupported type 415, malformed envelope 400, undecodable content 422, version conflict 409 and service failure 503. No stack trace or multipart configuration returned. The negative probe changes only the disposable legacy node and restores it in finally. No real APK claim.
