# G14 HTTP and WSS acceptance

The disposable test host uses PostgreSQL 16.16, Java 21, Maven 3.9.16, JWT Auth and TLS WebSockets. The new scenario uses independent legacy owner, current member and outsider identities. It compares HTTP history denial, concealed outsider denial, actual current subscription, SEND ACK, bidirectional fresh LIVE, retry suppression and PostgreSQL sequence state. Verified history is requested through the opt-in HTTP route and traversed in two pages.

This evidence covers the backend candidate only. Device-accessible TLS and physical Android A/B remain pending.
