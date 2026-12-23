# TV3 PHASE3 RUNTIME DATABASE REPORT

Frozen integration/tv3-final-p0-acceptance e01582d295f1a47cc9f6093e190cac92a7dbddcf tree fb7509e3f10595c6cd405e9d676f5a6a1670c603. Parent and later regression source c5a6de7d3f801fa80485de47f71ed4326bec4f04 (356 historical Verify). All three sources share backend/src/main tree fa6c855561f799aef545c0ebb754347232c9261f.

Executable from integration/tv3-backend-final-closure 1ee61f3664b5e3b455eeeeab22171dc565b28b05. Verified 149 archived Git entries against tested-source and SOURCE.sha256 under tv3-user-closure-final03. Java 21 Maven 3.9.16, mvn.cmd -o -B -f backend/pom.xml clean verify, 354 historical passes exit 0. Artifact mtime 2026-12-15T03:11:29Z. JVM PID 1 java -jar /run/stage/backend.jar, direct-disposable-test. Archive output, protected mount, container path and JVM fd 4 and 5 before and after app restart match 7bd031d11fcb18cee2ba1d474c00f04e60f133c1f36dff056b5fe5fca3453db9. Workspace backend/target from Dec 8 differs (c13047a99aee21b734123f8297cc7ed1c2e9262021660559747151f18207b3a1), excluded. No deployment.

See [database](TV3_POSTGRESQL_RUNTIME_REPORT.md) and runtime.txt.

Executable parent b06edcb0a831a1facfddd5d235ffb1d27a47e976 and tree 214771bc6635d56c1065b39af89560c17f69891a.
