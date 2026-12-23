# Transport scope

[Serving DTOs, required fields and status codes](../final-runtime/serving-openapi.json) · [Isolated operations](../final-runtime/openapi.json) · [Lab replay](../final-runtime/events.schema.json)

|Endpoint|Input → output|Gate and persistence|
|---|---|---|
|GET /api/v1/capabilities|bearer → capabilities|inbox.v1 true, read-cursor.v1 only on progress nodes, read-receipt.v1 false|
|GET /api/v1/inbox|filter and cursor → Inbox or ProgressInbox|Authorized rows, nullable title/avatar, 300 s absolute cursor, refetch after invalidation|
|PUT /api/v1/conversations/{conversationId}/read-cursor|C1Direct → progress|Current grant, observed visible prefix and revision|
|PUT /api/v1/groups/{conversationId}/read-cursor|C1Group → progress|Current membership period and revision|

Use the linked OpenAPI as the exact method and schema authority. Invalid session 401, hidden scope 404, changed operation 409, unavailable authority 503. Legacy WSS v2 unchanged. Do not advertise lab routes on Android. No official nexa.premium.v1 registration. SUMMARY_CHANGED requires refetch. Do not infer a contiguous event stream.

C1 authenticated ACK only, SEEN requires committed read progress. Unknown stays unknown. C2 replay uses nexa.premium.lab.v1. C3 quote IDs require visible originals. C4 DIRECT aggregates and GROUP self only. C5 ordered 1–8 distinct attachments, optional caption and upload operation UUID cancellation. C6 static consent and voice playback only under scoped laboratory routes. C7 canonical lab snapshot only. Public route registration, official WSS dispatch, full TV2 wire parity and member avatar disclosure are outstanding.
