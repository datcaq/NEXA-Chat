> Historical trial reference only. Superseded for serving by serving-openapi.json and TV3_ANDROID_HANDOFF.md.

# Serving contract
See docs/architecture/tv3/final-runtime/serving-openapi.json. No new wire fields.
A fresh connection requires a fresh subscription and HISTORY. Merge LIVE and HISTORY by messageId. The server samples liveAfter under the current authority. It is not the period first-visible sequence.
The two-second candidate revalidation loop reads up to 16 committed text successors per subscription in ascending sequence and excludes own messages. Local publication also triggers the same drain. No durable socket ACK or exactly-once promise. Backlogs can require multiple polls.
events.schema.json includes disposable trial replay and timeline.live metadata. No Premium negotiation or receipt disclosure on serving.

## Lab receipt semantics
TV2-P2-PREMIUM.md at 16df366e freezes lab-only status. Use openapi.json for the isolated endpoints. A 204 acknowledges an authenticated recipient operation. The sender reads required nullable deliveredAt and readAt. UNKNOWN if both absent in substance (explicit JSON null), DELIVERED if only deliveredAt exists, SEEN if readAt exists. No state property is added. Do not infer delivery from a committed SEND or manufacture deliveredAt from readAt. Reconcile by current scope after reconnect. A concealed 404 invalidates evidence. No public HISTORY revision field or public ACK route agreed.
The exact singleton offer and echo check for nexa.premium.v1 is opt-in only in the disposable wire trial. See TV3_PUBLIC_CONTRACT_DIFF.md. The trial supports canonical replay and unsolicited timeline.live metadata under current authorization. The lab uses nexa.premium.lab.v1 with explicit sync only. Deduplicate eventId within scope. READ_ADVANCED and SUMMARY_CHANGED can share a revision. Do not infer gaps from non-contiguous revisions. A reconnect requires a new subscription and a REST refetch.
