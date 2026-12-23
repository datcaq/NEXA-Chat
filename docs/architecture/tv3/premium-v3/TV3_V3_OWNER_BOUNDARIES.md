# Responsibility and release gates

TV1 owns Android views, Home, lifecycle, clipboard and visible/read policy. TV2 owns transport, DTO mapping, DIRECT negotiation, WSS and media interoperability. TV3 owns database safety, current authorization, persistence and integration evidence. Each owner must approve their part before activation. No production activation (R05 rejected), PR #41 unchanged.

TV3 registers Inbox and discovery under an explicit disposable candidate flag only. Android source, existing controller registrations, WSS frames, Flyway, staging and shared runtime remain outside the change. A live trial needs a separately approved host, CA, devices, rollback and owner review.
