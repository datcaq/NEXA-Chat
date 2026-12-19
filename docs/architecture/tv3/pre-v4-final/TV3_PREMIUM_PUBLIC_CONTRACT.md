# Serving contract
See docs/architecture/tv3/final-runtime/serving-openapi.json. No new wire fields.
A fresh connection requires a fresh subscription and HISTORY. Merge LIVE and HISTORY by messageId. The server samples liveAfter under the current authority. It is not the period first-visible sequence.
The two-second candidate revalidation loop reads up to 16 committed text successors per subscription in ascending sequence and excludes own messages. Local publication also triggers the same drain. No durable socket ACK or exactly-once promise. Backlogs can require multiple polls.
events.schema.json describes lab replay only. No Premium negotiation or receipt disclosure on serving.
