# Serving structure and JAR reconciliation

Test source was 7326ceb5669f8040b45763720d8e91f193e54e45 with backend tree a8cc1e6936c05b24540990006b49319ea764c13e. The corrected probe is in 0c1eb2ea. All runs used private disposable PostgreSQL 16.16 on loopback ports 42443–42445 with a separate Compose project per run. No deployed database or published migration was changed.

## Diagnosis

The unmodified serving_probe.py with only the local port substitution reproduced TV1's failure at line 134 on project nexa-day7-p0serv-07b57c6bee4a after authenticated HTTPS and WSS. The query below returned 1|f.

    SELECT version, to_regclass('premium_lab_history') IS NULL FROM serving_revision;

The old check described basic serving. start.ps1 -Serving removes the lab marker and flags, and does not enable the Premium service. The basic deployment still requires 1|t. start.ps1 -Serving -Premium also enables receipts and supplies premium_serving_opt_in. Both app and replica run serving-candidate. The legacy node has progress disabled.

PremiumLab.java registers the lab controller only under direct-disposable-test with lab enabled and serving excluded. ServingRuntime is a distinct scheduled service enabled by the private Premium serving flag, excluding disposable lab and production profiles. Its shared PremiumRuntime constructor checks the database and mutually exclusive markers, then invokes Flyway on premium-lab and premium-unified. The historical table name is common to the two modes. The table records baseline 0 plus ten SQL migrations, all successful. serving_restore.py already checks that same ledger. The presence of this ledger alone cannot identify a lab bean.

The corrected test verifies revision 1, all three service profiles, absence of lab flags and lab opt-in, and the individual serving flags. It requires the correct serving opt-in and exact successful ledger for Premium, or absence of both ledger and opt-in for basic. It repeats the checks after PostgreSQL restart. The closed capability check also used a basic-only second registry. Both replicas now validate exact keys and boolean types for the selected configuration. The isolated QR and sender flags apply to cumulative builds only. This baseline test used neither.

## Reproduction

From the repository root use a fresh private directory per command sequence. Use the pinned JAR digest below. Run only one project at a time. The checked-in launcher uses 36443–36445 and subnet 10.239.218. For parallel verification we substituted the private ports and subnet 10.239.233 in copies of stack.py and serving_probe.py.

    $r = "docs/architecture/tv3/final-runtime/runtime"
    & "$r/start.ps1" $jar $basic $hash -Serving
    python "$r/serving_probe.py" $basic
    docker compose -f "$basic/compose.yaml" down
    & "$r/start.ps1" $jar $premium $hash -Serving -Premium
    python "$r/serving_probe.py" $premium
    python "$r/upgrade.py" $premium
    docker compose -f "$premium/compose.yaml" down
    & "$r/start.ps1" $jar $push $hash -Serving -Premium
    python "$r/serving_premium.py" $push
    python "$r/serving_restore.py" $push
    docker compose -f "$push/compose.yaml" down

Basic project nexa-day7-p0serv-321f3b845c35 and Premium project nexa-day7-p0serv-07b57c6bee4a passed the complete structure probe including authenticated discovery, WSS, concurrent progress, GROUP cursor, blocked access, privileged path denial, logout, PostgreSQL restart, and readiness 204 → 503 → 204. The Premium populated clone passed restore, injected rollback and lock timeout, repeat overlay, media linkage and clone credential retirement. Preserved digest was 7f3964eb0b5bd1cee2a5f186850ebba3. The division by zero and lock errors were expected negative controls.

## Artifact comparison

| Artifact | SHA-256 | Source and availability |
| --- | --- | --- |
| TV3 notification candidate and physical01/combined9067 copy | fe719d5198939feca775b3b4570cfbca0d088e9687874fa20945805ad9680945 | Both files hashed locally. Baseline source as above. |
| Local Maven 3.9.11 Java 21 package | 937583b5fa9488c9e74e97ab979f7f877414cd3333f7a4aa797b93e48efff984 | Rebuilt from the above backend tree for byte comparison only. |
| TV1 | 98b9f8a8b553798b0a51b822589f0dd6f310b7b2c2179001c3bf3e6c0e16b86b | Reported by PHYSICAL-TEST-TV3-0ed10302.zip README at the same baseline. JAR NOT_AVAILABLE. |
| TV2 | a0fd4d6b… | NOT_AVAILABLE. Full digest, source and runtime unverified. |

The TV3 comparison found 635 file entries. All 418 application classes, all 72 embedded dependencies, loader, manifest, indexes, Maven metadata and application configuration matched. Of 39 SQL resources, nine differed solely by CRLF versus LF in the Windows checkout rebuild. These were Package 2 versions 506, 509, 511, 512, 514–517 and V4 402. Timestamp differences affected 463 entries. No changed logic was observed in these two JARs. A separate LF Git archive rebuild changed the line endings of other resources. The original artifact has mixed endings. The Java 21 manifest specifies Spring Boot 3.5.16, backend 0.1.0 and com.nexa.chat.backend.NexaBackend. No embedded git.properties or build-info.properties attests a commit. The archived notification configuration enables serving-candidate and Premium on the two progress nodes and message incoming on both. External configuration must be verified separately for each deployment.

Run python runtime/compare_jars.py first.jar second.jar from this document directory. It fails on any entry payload difference, including line endings. TV1 and TV2 payloads, dependencies, resources, manifests and runtime settings could not be compared. No equivalence is claimed. Calling and notification regression on the integrated build remain separate from these structure results.
