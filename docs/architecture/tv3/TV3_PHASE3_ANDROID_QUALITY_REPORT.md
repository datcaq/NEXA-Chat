# Android quality at 9d97a8257c8cf8cf71de992546a21de58e160454

Debug and release assembly, lint and 502 debug unit tests completed with Gradle exit 0. Debug lint 0 errors and 42 warnings. Release lint 0 errors and 33 warnings. No lint suppressions or baseline added.

The 57 Vietnamese Groups strings are available under values-vi with their original placeholders. The default resources already used Vietnamese and remain Vietnamese. App name remains NEXAChat. API 27 navigation styling moved to values-v27. The debug loopback domain excludes subdomains. A mirrored local back icon removes private AppCompat dependency. AndroidX ExifInterface replaces the platform reader.

Remaining debug warnings include eight dependency/toolchain updates and eleven version catalog suggestions, four potential overdraws, seven optional newer layout attributes, seven apparently unused resources including a debug manifest option, three programmatically constructed messaging views without layout preview constructors, one typography suggestion and a Vietnamese quantity string with invariant noun form. Review with UI owners before resource removal, dependency upgrades or layout changes. The AndroidX dependency introduced one catalog suggestion.

Release remains unsigned. Requires a release keystore, key alias, protected credentials, release signing configuration and verification of the resulting certificate fingerprint. The debug certificate does not qualify. No release endpoint configured.

## Reproduce on Windows

Set JAVA_HOME to JDK 21 and ANDROID_HOME to the SDK with platform 37. Resolve dependencies online once if needed. Run from the tested source.

~~~powershell
.\gradlew.bat --offline --no-configuration-cache :app:testDebugUnitTest --tests '*GroupSocketBindingTest'
.\gradlew.bat --offline --no-configuration-cache --continue :app:testDebugUnitTest :app:lintDebug :app:lintRelease :app:assembleDebug :app:assembleRelease
~~~

Debug and unsigned release hashes identify the recorded build only. The signed debug APK may vary with the local debug key.
