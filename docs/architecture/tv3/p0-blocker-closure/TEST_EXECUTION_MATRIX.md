# Test execution matrix

The focused GROUP WSS class exercises the actual HTTP lifecycle candidate, PostgreSQL membership/owner state and the shared TLS WSS transport. The full backend regression also includes DIRECT TEXT, Media, Auth, Contacts, Group history and the four original TV1 regression cases. Focused counts overlap full Verify.

Tested 8949552f4eaa42653759bc63bbfd3e21a083b6b7. GroupWss 9 PASS and full Verify 317 PASS. Each suite exited 0 with zero failures, errors and skips.

Focused coverage includes two concurrent exact transfer retries, repeated concurrent leave, rollback on zero-owner database updates and recipient denial after actual HTTP removal. Existing tests cover retired cursor/rejoin and dispatch fences. Leave/remove vs invite acceptance and ADMIN removal denial were not separately exercised through the new endpoints in this run.

[Counts and timestamps](TEST_RESULTS.csv) · [Source hashes](SOURCE.sha256) · [Evidence hashes](EVIDENCE.sha256).
