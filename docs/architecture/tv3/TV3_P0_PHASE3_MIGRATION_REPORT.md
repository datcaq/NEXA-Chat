# Migration scope

Tested revision `9d97a8257c8cf8cf71de992546a21de58e160454`.

No change to backend from 7207260. Only production Flyway resource is V1__shared_conversations_and_group_invitations.sql. Verify with `git diff --exit-code 7207260 9d97a82 -- backend`. Disposable test DDL does not establish shared database lineage. No shared migration executed.

The disposable suite logged a nonconforming migration filename and Hikari closed-connection validation warnings. No test failed. Investigate these warnings before any shared rollout. Test resources include unversioned candidate SQL and a test-only V2. No shared environment was inspected.
