# NEXA Final rebuild

This branch pairs the Android tree of 7f2a5eb4a779a043517772efa13970c3e9764de1 with backend/ from 444cb93319d81bc3e32d110731dfff8b217d8915. It does not deploy anything.

## Windows build
Use Java 21, Maven 3.9.11 on PATH, Android SDK 37.0 with Build Tools 36.0.0 and ANDROID_HOME set. The Gradle wrapper uses 9.6.0. A first build may need access to Maven and Gradle repositories.

    git clone -b feature/tv3-final-rebuild --single-branch https://github.com/datcaq/NEXA-Chat.git
    cd NEXA-Chat
    .\REBUILD.ps1

For the physical demo build, supply the owner's private RUN folder outside Git. This variant uses its public CA resource, the physical debug app suffix and the flags in physical-flags.txt. Keep the original Android debug signing identity for in-place updates.

    .\REBUILD.ps1 -PrivateDir 'D:\01_PROJECTS\NEXA-PRIVATE-BACKUP\RUN'

Use -Offline only if dependencies are cached. Use -Maven with an absolute path to mvn.cmd if needed. The script packages the backend with tests skipped and assembles a debug APK. Output paths are backend/target/backend-0.1.0.jar and app/build/outputs/apk/debug/app-debug.apk.

## Restoring the private demo
Cloning recovers source only. On the original Windows laptop start Docker Desktop in Linux container mode. Use the private RUN folder with its configuration, certificate chain, pinned original binaries and verified PostgreSQL dump. Run RESTORE.cmd once only when the Final volume is absent. It refuses an existing database. Use START-SERVER.cmd for subsequent starts and START-DEMO.cmd for the two USB devices. Keep the USB devices and laptop on a trusted private network.

The lab TLS certificates are short-lived. Renew expired certificates and update the app trust resource when changing CA. Never disable TLS validation. A new JAR can have a different archive hash. Do not replace the pinned demo JAR or APK without retesting and updating the launcher. Keep all private data, signing keys, credentials and backups outside Git.
