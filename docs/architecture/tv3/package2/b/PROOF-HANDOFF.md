# TV2 disposable C proof handoff

Use only a trusted disposable development host, locally authorized AVD and private Package 2 run directory. Dependencies include Python cryptography, websocket-client, PyYAML, local Docker Compose and Android platform-tools. Never use remote Docker or remote ADB. Start a fresh isolated stack with NEXA_LOCAL_ACCOUNT_PROBE=1. Only the three synthetic A/B/C fixtures are accepted. Use the original credentials locally, never put them into command arguments, instrumentation extras, screenshots, Git or logs. Disable test recording and HTTP body logging. No public proof route exists.

From the extracted root, on a dedicated disposable run, execute the host HTTPS/WSS regression once, last, **instead of** lifecycle.py. It consumes C, cancels its deletion intent and leaves C disabled.

    python docs/architecture/tv3/package2/b/proof_runner.py RUN_DIR accept

Use another fresh stack for the Android test. TV2 cfd9e1bd currently lacks the following instrumentation reader. This is a test-only integration requirement for TV2, not a public wire change.

1. Authenticate C and obtain its canonical actor UUID. In the debuggable app process create files/tv3-RESET as a private FIFO via android.system.Os.mkfifo with mode 0600. Create files/tv3-RESET.json with just actor and purpose keys (UUID string, RESET). Do not reuse existing paths. Do not request the challenge yet.
2. On the host, pass the trusted local installed debug app APK file path for hash comparison, not the instrumentation APK. Use the exact emulator serial and applicable package (com.nexa.chat or com.nexa.chat.deviceb).

       python docs/architecture/tv3/package2/b/proof_runner.py RUN_DIR android emulator-5554 com.nexa.chat APK_PATH RESET

3. After ARMED, request recovery once using AccountHttp for fixture C. The runner polls for at most 90 seconds for a newly issued, unexpired RESET specific to C. Start the FIFO reader before submitting the request. Read exactly 43 ASCII bytes followed by EOF, no newline, using a bounded background task. The host transfers only through adb shell -T run-as stdin. The write timeout is five seconds. Feed the bytes as a char array directly to reset. Do not log or show the value. Clear buffers and unlink both files in finally, including failure or timeout. Do not use a regular file. Never export the app directory. Reauthenticate with the new password.
4. For PHONE repeat with files/tv3-PHONE and files/tv3-PHONE.json using purpose PHONE plus sessionId from the current login. Start the same command with PHONE replacing RESET. After ARMED request phone change to the established unused synthetic number ending in 0158. Call confirmPhone with the same authenticated session. Verify old phone denial, canonical UUID preservation, prior session retirement and replay denial.
5. Discard the disposable environment after verification. The host's FIFO write is not proof of Android acceptance. Review test-owned logs and reports locally for accidental exposure before sharing. Never export mailbox data. No numeric SMS OTP or production delivery is involved.
