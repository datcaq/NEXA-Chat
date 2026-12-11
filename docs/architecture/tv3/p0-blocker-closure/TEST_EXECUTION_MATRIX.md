# Test execution matrix

The focused GROUP WSS class exercises the actual HTTP lifecycle candidate, PostgreSQL membership/owner state and the shared TLS WSS transport. The full backend regression also includes DIRECT TEXT, Media, Auth, Contacts, Group history and the four original TV1 regression cases. Focused counts overlap full Verify.

Tested 8949552f4eaa42653759bc63bbfd3e21a083b6b7. GroupWss 9 PASS and full Verify 317 PASS. Each suite exited 0 with zero failures, errors and skips.

Focused coverage includes two concurrent exact transfer retries, repeated concurrent leave, rollback on zero-owner database updates and recipient denial after actual HTTP removal. Existing tests cover retired cursor/rejoin and dispatch fences. Leave/remove vs invite acceptance and ADMIN removal denial were not separately exercised through the new endpoints in this run.

[Counts and timestamps](TEST_RESULTS.csv) · [Source hashes](SOURCE.sha256) · [Evidence hashes](EVIDENCE.sha256).

## Successor focused runs

Run 02 returned 10 PASS. It exercised competing transfers to different targets, ADMIN removal denial and actual HTTP removal at both WSS delivery gates. [Run 02](TEST_RESULTS-02.csv).

Run 03 returned 11 PASS on 87ef559a23d76bd7d4cbb78897a44212748b64c5. It added a fresh invitation acceptance race against old-period leave and removal, then checked the active period and rejected stale mutations. Both focused runs exited 0 with no failures, errors or skips. [Run 03](TEST_RESULTS-03.csv).

The only backend path changed after the 317-test build is a test class. The published JAR and full Verify remain attributed to the original lifecycle source.
