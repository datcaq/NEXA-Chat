# Test execution

Initial run `tv3-p0-final-closure-01` stopped before Maven because the Docker engine pipe was unavailable. Run `02` stopped at compilation because v2 schema selection landed in the DIRECT handler. The correction confines v2 selection to the GROUP handler. Both evidence directories were retained. Android lint, instrumentation and APK evidence await an installed SDK and integrated client, with no SDK configured in the inspected workspace.

Verified source 8c17f2eec987232074d50b47177c6c6c7dfec9ef on PostgreSQL 16.16. Logs, commands and Surefire XML are in test-artifacts/tv3-p0-final-closure-03/.

- GroupWss — 17 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.
- Verify — 325 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.

Exact-JAR DIRECT HTTPS/WSS smoke and Compose cleanup exited 0. GROUP WSS runs on the disposable integration host. [Evidence manifest](TV3_FINAL_CLOSURE_EVIDENCE.sha256) · [Mounted evidence manifest](TV3_FINAL_CLOSURE_MOUNT.sha256).
