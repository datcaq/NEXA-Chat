# H06 review candidate

Opt in per GROUP POST /realtime/subscriptions with X-Nexa-Retirement: 1. Existing clients receive no unsolicited new event. A retired binding produces this proposed JSON shape on its current connection.

```json
{"type":"subscription.retired","schemaVersion":1,"connectionGeneration":"<uuid>","subscriptionId":"<uuid>","conversationId":"<uuid>","membershipPeriodId":"<uuid>","visibilityRevision":"1","code":"NOT_FOUND"}
```

Match the exact live binding. Ignore old or duplicate events. Clear presentation, cursor and unsent stale operations, then resolve current membership before a new subscription on foreground or reconnect. Concealed HTTP 404 denies access. Dispatch and enqueue recheck admission. Idle sweep default 15 seconds, configurable 1–30 seconds after the previous scan. Observation includes scan and socket queue time, with no hard network deadline. Disconnect or an authority failure must also invalidate the binding. The test uses 2 seconds and an 8 second receive deadline. No Android acceptance claimed.
