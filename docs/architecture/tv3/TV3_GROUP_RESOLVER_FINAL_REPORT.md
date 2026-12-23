# GROUP production resolver

Candidate `GET /api/v1/groups/{group}/members/{self}/current-period` and history provide server-authoritative period and cursor checks. TV2 ref `ecd4f41` contains a fail-closed host placeholder. TV2 and TV3 still need to wire the authenticated resolver, project revision/cutoff as agreed, and exercise foreground/reconnect against the installed host. [Phase 2 owner decisions](TV3_PHASE2_OWNER_DECISIONS.md)
