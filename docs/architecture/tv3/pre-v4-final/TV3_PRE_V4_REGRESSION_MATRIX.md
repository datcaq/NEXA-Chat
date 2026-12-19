# Scope of this binary
|Area|Executable evidence|Open action|
|---|---|---|
|C01 GROUP text|PostgreSQL, HTTP and WSS cross-node, ordered bursts, simultaneous publishers, H06, restart|TV2 debug digest and device retest. Disconnect exactly at ACK not independently repeated|
|C02 DIRECT media|Four bounded rounds, one with intermediate restart|TV3 investigate original concealed 404 and remaining transfer races|
|C03 receipts|Serving false|TV2 and TV3 align public ACK and nullable authorized HISTORY DTO, then register and test|
|C04 Premium WSS|Legacy only on serving|TV3 wire authenticated recipient dispatch and bilateral subprotocol, TV2 test real negotiation|
|C05 Reply|Lab only|TV3 and TV2 verify quote redaction and public fingerprint parity|
|C06 Reaction|Lab only|TV2 and TV3 map normalized port to exact public HTTP and event schema|
|C07 GROUP MEDIA|Lab only|TV3 public ordered settlement and cancellation parity with TV2 transport|
|C08 Location, C09 Voice, C10 timeline|Lab only|TV3 prove safe ordering for populated legacy conversion and canonical HISTORY/LIVE before activation|
|C11 Inbox/Read, Archive/Work|Lifecycle probe checked read, badge, preference invalidation|TV1 APK regression pending|
|C12 Package|See release assets|Cold restore not repeated on this JAR|
Lab-only means prior isolated implementation, not a result of this serving run. No APK or production acceptance.
