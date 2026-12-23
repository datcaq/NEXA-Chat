# Retirement and reconnect

Tested revision `9d97a8257c8cf8cf71de992546a21de58e160454`.

BLOCKED_OWNER_DECISION. Explicit close invalidates subscription and authority. A delayed response cannot restore a closed binding. Authorization errors, account loss, period drift and mismatched generation deny use. Existing GroupHostSession invalidates presentations on refresh. No production event listener, bounded idle scheduler or link between socket and presentation was enabled.

TV2 must pin retirement type, identity, revision, ordering, error and recovery rules and maximum idle interval. TV1 must confirm lifecycle integration. Device tests for queued LIVE, offline removal, stale cursor, duplicate or reordered event, reconnect and rejoin remain outstanding. A cached subscription match alone cannot authorize display.
