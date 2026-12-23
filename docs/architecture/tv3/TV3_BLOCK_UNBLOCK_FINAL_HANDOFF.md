# Block and unblock

Source 884ac9b00bff99b6b944dd4fd6dbaffca8e32b63. [API](TV3_BLOCK_PRIVACY_API_CONTRACT.md) and [ordering](TV3_DIRECT_BLOCK_AUTHORIZATION.md). Existing pair or DISCOVER precedes first PUT. GET discloses own direction only. DELETE never restores a DIRECT grant. Both directions deny new operations and disclosure while effective. Auth remains valid. GROUP membership and history stay independent.

[PostgreSQL and WSS evidence](TV3_P0_USER_API_TEST_MATRIX.md) verifies three blocked waiters, zero post-block sequence allocation, queued LIVE cancellation and unrelated subscription capacity. The original implementation is local to one JVM. Multi-node evidence and limitations belong to the final closure report. TV2 review required.
