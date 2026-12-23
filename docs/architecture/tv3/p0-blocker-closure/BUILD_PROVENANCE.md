# Build provenance

The candidate was built from a Git archive of the exact executable commit. The runner records Java 21, Maven 3.9.16, PostgreSQL 16.16 and the Docker image identity. Its database binds only to loopback. The disposable test profile enables GROUP lifecycle and WSS for tests with generated TLS material and temporary credentials.

Run the repository's `backend/scripts/run-tv3-final-p0.ps1` with exact `-ExpectedHead`, an unused `-RunName`, JDK 21, Maven 3.9.16 and `-Suite @('GroupWss','Verify')`. The runner archives backend inputs and records the exact Maven arguments, suite exit codes and artifact paths. [Test matrix](TEST_EXECUTION_MATRIX.md).
