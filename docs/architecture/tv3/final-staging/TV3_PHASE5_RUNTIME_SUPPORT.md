# TV3 PHASE5 RUNTIME SUPPORT

Run [Observe-TV3.ps1](Observe-TV3.ps1) with PowerShell 7 from the staging host before and after each scenario. Checks container IDs, health, last ten minutes of backend log counters and read-only sequence, period and media state. Initial observe.txt shows healthy and zero ERROR hits. No request IDs or socket lifecycle in sampled Spring logs. Caddy has no access log configured. Capture client timeline with existing identifiers. [Instructions](TV3_ANDROID_AB_RUNTIME_MONITORING_GUIDE.md).
