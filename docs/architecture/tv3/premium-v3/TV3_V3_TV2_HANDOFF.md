# TV2 targeted C1/C2 confirmation

Please confirm or amend only the following items against the published candidate.

1. [C1](TV3_V3_C1_READ_THRESHOLD_CONTRACT.md) uses persisted messageId, throughMessageId, visibilityRevision and the complete observedMessageIds prefix, X-Direct-Authority or GROUP membershipPeriodId. Confirm the exact fields, gap handling, initialization and error codes before any write binding.
2. [C2](TV3_V3_C2_CAPABILITY_CONTRACT.md) uses authenticated GET /api/v1/capabilities and the three agreed names, absolute cursor TTL and R1 error shape. Confirm discovery placement, equality-only snapshot revision, item sequence and invalidation behavior. See [OpenAPI](TV3_V3_OPENAPI.yaml) and [Inbox vectors](TV3_V3_VECTORS.json).
3. [W1](TV3_V3_WSS_EVENTS.md) requires explicit bilateral negotiation on the existing socket. Confirm subprotocol, event names, recipient-specific non-contiguous revision domains, deduplication and recovery [vectors](TV3_V3_WSS_VECTORS.json). No new frames enabled.

Keep existing DIRECT and GROUP transport until exact binding is confirmed. No aliases or second socket. Do not treat receipt or cursor capabilities as available. Current ACK means persistence only. See [source and evidence](v32/README.md).
