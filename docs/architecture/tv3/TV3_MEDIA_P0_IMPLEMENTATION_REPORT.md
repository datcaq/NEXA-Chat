# TV3 Media P0 implementation

Status **PARTIAL**. Local binary staging and content checks are implemented. Upload, message linkage and download service registration are blocked on approved shared Messaging and metadata contracts. The integration branch is `integration/tv3-final-p0` from `4a042d46cd971e81587b8da54b7fc4f1778d2abf`. The proposed contract commit is `b76a2ec92c1b8286875effba18e6be3c604ecd7d` and the storage commit is `0ac94a533e5d1a9be1d608312fae6b6bfa2af82e`. The [final handoff](TV3_FINAL_P0_HANDOFF.md) records where to get the exact published HEAD.

The source change is `LocalMediaStaging.java` plus `LocalMediaStagingTest.java`. A caller supplies an existing absolute staging directory and per-kind limits. The implementation streams data into a server-generated temporary file, applies byte caps, calculates SHA‑256 and checks the bytes against the declared format. Image checks include real format recognition, dimensions and terminal markers. PDF checks validate its envelope. MP4 checks inspect the brand and bounded top-level box layout. None of these checks establishes media playback or malware scanning. The returned handle supports local streaming, and closing the handle or encountering a write/validation failure cleans up the temporary file.

| Acceptance item | Result |
| --- | --- |
| JPEG/PNG, PDF, MP4, MIME mismatch and size | **ACCEPTED** for the local storage unit-test scope. MP4 test data exercises container structure. |
| Failed input stream or unavailable storage directory | **ACCEPTED** for local cleanup and failure propagation. |
| Upload/download authorization and revocation, message linkage, duplicate or concurrent retries, lost ACK, DB outage, committed orphan retention | **BLOCKED** on shared message binding and a reviewed persistent metadata writer. No end-to-end test was run for these operations. |
| Android preview and playback | **DEFERRED** to TV2 after the wire is accepted and an authenticated endpoint is available. |

Focused Maven `LocalMediaStagingTest` passed 5 tests with zero failures, errors or skips and exit 0. Temporary files left by process death still need a durable orphan policy tied to metadata. TV2 supplies the approved media-send representation and idempotency fingerprint. TV1 reviews session and visibility rules. TV3 supplies metadata persistence and authorization-aware transport only after those contracts are settled. [Proposed wire and lifecycle](TV3_MEDIA_P0_CONTRACT.md).
