# TV3 independent V4 P1 candidate

Backend source fdfaad02fd4f36f4fa92006bb34fe4f86a986b88 on codex/tv3-v4-p1-account-conversation-management, based on 9501549f5f158512f76c140c838c95d2003a2ef2. Publication adds documents, probes and sanitized evidence only. [Regression matrix](TV3_V4_P1_REGRESSION_MATRIX.md) · [OpenAPI](../final-runtime/serving-openapi.json) · [discovery](../premium-v3/TV3_V3_C2_CAPABILITY_CONTRACT.md) · [migration](TV3_V4_P1_MIGRATION_REPORT.md).

Session inventory and revoke, Archive and Work are enabled only on the two isolated V4 replicas. Production defaults remain OFF. Password change is internal only. No Premium merge, public activation, OTP delivery, deployment or Android changes.

## Artifact identity

The release candidate tv3-v4-p1.jar is the exact executable used on both replicas. SHA-256 b66a711a08f0e7ce1cd140a1510345ebe87efd031965cc06419606f7f026be6a. Built by Maven package -DskipTests from the same backend source while the archived clean verify ran independently. The clean verify JAR SHA-256 is 3b10f2bd0ce9614f8fe807a22d51213cf2880d7dabb43de2475750ac1b34cfe7. Both archives have identical entry names and identical decompressed bytes for every entry. The binary and raw logs are local in the sibling p1-evidence directory. Git carries [source hashes](evidence/SOURCE.sha256), [runtime identity](evidence/runtime.txt.txt), [sanitized exchanges](evidence/vectors1.log.txt) and [evidence hashes](evidence/EVIDENCE.sha256).

## Reproduce from repository root

Use PowerShell 7, JDK 21, Maven 3.9.16, Docker Desktop Linux, OpenSSL and Python with PyYAML, bcrypt, websocket-client and Pillow. Use a fresh private directory outside the checkout. Never point probes at shared data. The launcher creates a unique Compose project with private CA and disposable credentials. The legacy control uses 127.0.0.1 port 39443 and the candidate replicas use 39444 and 39445.

~~~powershell
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$d='docs/architecture/tv3/v4-p1-implementation'
$e=(New-Item -ItemType Directory -Path "../p1-run-$([guid]::NewGuid())").FullName
& ./backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead (git rev-parse HEAD) -Suite Verify -EvidenceRoot $e -Maven mvn.cmd -Online
$jar=(Get-ChildItem "$e/*/tested-source/backend/target/*.jar" -File).FullName
$hash=(Get-FileHash $jar).Hash
python "$d/prepare.py" "$e/tools"
& "$e/tools/start.ps1" -Artifact $jar -Directory "$e/private" -ExpectedSha256 $hash -Serving
foreach ($probe in 'vectors','restart','authority','lineage','bounds') {
  python -B "$e/tools/$probe.py" "$e/private"
}
python -B "$e/tools/friends.py" "$e/private" --before
& "$d/internal.ps1" "$e/private" "$e/classes"
python -B "$e/tools/friends.py" "$e/private"
docker compose -f "$e/private/compose.yaml" stop
~~~

To replay the published binary instead of a rebuild, set $jar to the absolute path of tv3-v4-p1.jar and $hash to the published SHA-256 before calling start.ps1. Keep the generated private directory out of version control. The bounds probe temporarily sets a disposable revision to the signed maximum and restores it. Do not run on a live system.

[TV1 handoff](TV3_V4_P1_TV1_HANDOFF.md) · [TV2 handoff](TV3_V4_P1_TV2_HANDOFF.md). Next review proof strength and the archive DTO, then exercise the real GROUP leave endpoint after lifecycle approval.
