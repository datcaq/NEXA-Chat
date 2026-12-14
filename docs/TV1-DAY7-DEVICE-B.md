# Day 7 Device B

Use a separate emulator or physical test device with its own data. Device B builds have application ID `com.nexa.chat.deviceb` and test ID `com.nexa.chat.deviceb.test`. The regular application ID remains available for Device A. The runner selects a serial explicitly and does not clear device data.

## Install

From the repository root:

```powershell
.\scripts\run-day7-device-b.ps1 -Serial $serialB -Origin $approvedHttpsOrigin
```

Use the same HTTPS origin and corresponding WSS host as Device A. Device B Contacts uses the verified foreground Auth session. The WSS-capable demo APK still needs the TV2 Android transport on Device B. This branch prepares Auth, Contacts and test configuration.

Use a trusted host certificate where possible. For a private lab CA, install only the approved CA on the disposable test device using Android's certificate settings and add `-DisposableUserCa`. The opt-in debug config keeps hostname verification and forbids cleartext. Release configuration and the default debug trust configuration are unchanged. Never import the backend private key or use production credentials.

## Fixture modes

Set the listed environment variables in the invoking PowerShell process with disposable account values. Then invoke the install command with the listed `-Mode`. Test mode builds and installs Device B APKs and runs exactly one test. A missing fixture or an assumption skip is not reported as a pass.

| Mode | Environment variables with prefix `NEXA_FIXTURE_` | Host prerequisite |
|---|---|---|
| `Switch` | `authPhoneA`, `authPasswordA`, `authPhoneB`, `authPasswordB` | Two provisioned accounts, login and self-profile |
| `RevocationRelay` | `authPhoneA`, `authPasswordA` | Existing disposable loopback relay must revoke the session between login and self-profile. Set up the serial-specific `adb reverse` before invoking. |
| `Demo` | `authPhoneA`, `authPasswordA`, `authPhoneB`, `authPasswordB` | Verified Auth through the fixture host with the local debug-only Contacts demo |
| `Remote` | `contactsFixtureA`, `contactsFixtureB`, `contactsFixturePassword` | Two fresh accounts with the same disposable fixture password, no existing friendship or pending invitation, and B opted into phone discovery. Enable the Contacts candidate on the disposable backend. |

Fixture values are passed to instrumentation only and stay outside Gradle configuration, APK source and Git. Use new fixture accounts for the Remote test after a successful run because it persists friendship.

## Live A/B acceptance

1. TV3 starts the agreed disposable combined host with Auth, Contacts, DIRECT REST and WSS, provisions distinct A/B and outsider C accounts, opts B into discovery, and supplies the approved trust chain and initial DIRECT policy setup. Keep production switches unchanged.
2. Install compatible TV2 realtime APKs on separate devices. Launch A with account A and B with account B against the same origin. Confirm different verified UUIDs, sessions and connection generations. Use the TV1 B setup above for its Auth/Contacts configuration.
3. A searches B by canonical E.164, sends one invitation, and B accepts from its inbox. Both see the friendship. Confirm one persisted request and friendship. Then OPEN DIRECT with owner-approved active pair/grant and history policy. Friendship creation itself does not mint a DIRECT grant.
4. Send A → B and B → A. Verify authorized sender ACK and matching recipient LIVE. Compare message UUID and sequence with REST history and PostgreSQL. Exact retry must preserve message identity and avoid a duplicate row or LIVE.
5. Reconnect one device and resume via authorized REST history. Confirm a new generation and that the old subscription cannot receive new LIVE. Revoke or logout B, confirm its previous bearer and connection cannot read or receive protected messages, then switch B's device to C. Confirm no previous-account history, routes or queued LIVE leak to C.
