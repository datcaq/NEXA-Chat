# Privacy for TV1

Source 884ac9b00bff99b6b944dd4fd6dbaffca8e32b63. [Exact endpoints and examples](TV3_BLOCK_PRIVACY_API_CONTRACT.md). GET /api/v1/users/me/privacy defaults to false/0 for an absent row. PATCH with {"expectedVersion":0,"discoverable":true} increments once. Only one setting exists so an empty patch is invalid. A stale version returns 409 PRIVACY_VERSION_CONFLICT. A 401 invalidates the current session view. Clear picker results after opt-out.

V4 preserves explicit opt-ins and inserts false for missing owners. The eligibility fence serializes search and mutation. Neither membership, friendship nor grant is removed by opt-out. Contacts and group phone search enforce discoverability. Group friend pagination applies eligibility first. [Verified cases](TV3_P0_USER_API_TEST_MATRIX.md) include concurrent opt-out, block precedence and expired credentials. Android acceptance pending.
