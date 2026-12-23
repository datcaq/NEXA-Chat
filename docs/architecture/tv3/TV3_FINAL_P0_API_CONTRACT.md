# GROUP SEND v2 API contract

Send over the existing authenticated WSS connection after HTTP subscription admission and obtain the period from the current-period route. Preserve identifiers as canonical UUID strings.

```json
{"type":"group.message.send","schemaVersion":2,"conversationId":"<group>","connectionGeneration":"<ready generation>","subscriptionId":"<http subscription>","payload":{"membershipPeriodId":"<period>","clientMessageId":"<operation>","body":"hello"}}
```

The supplied period, subscription and generation are preconditions. The server matches its socket binding and then checks the current database period, eligibility epoch, visibility revision and live binding before sequence allocation. A denied binding receives `sync.error` with `NOT_FOUND`. Existing committed operation replays return the original ACK under current matching authority. ACK and LIVE retain v1 shape. Candidate setting `nexa.messaging.group-wss-candidate.require-period=true` rejects v1 GROUP SEND. Enabling that setting requires a client rollout that emits v2.

[Existing REST contract](TV3_G14_CORRECTION_HANDOFF.md) · [Media R1](TV3_MEDIA_CONTRACT_R1_FINAL.md)
