# Release optimization

Google Play reported 0% obfuscation for the earlier DoorTree release. The release build disabled minification. Release builds now enable R8 optimization, shrinking and obfuscation plus resource shrinking, using `proguard-android-optimize.txt` and library consumer rules. The explicit opt-out of optimized resource shrinking was removed. Debug builds retain their ordinary behavior.

No app-wide keep rules were added. The app uses kotlinx.serialization-generated serializers and manually maps database snapshots; the inspected app code does not reflectively deserialize custom Firebase model classes. Firebase, Credential Manager and serialization dependencies supply consumer rules.

## Validation on November 17, 2026

- `./gradlew :app:bundleRelease :app:testDebugUnitTest` completed successfully; 48 unit tests passed. The unit tests use the debug variant and do not establish physical-device behavior of the minified app.
- Android CLI analysis of the release bundle reported obfuscation **68.36%**, optimization **67.76%** and shrinking **68.21%**, each above 25%.
- Uncompressed DEX size: **5,879,352 bytes** (5.61 MiB). Bundle size: approximately 8.39 MiB.
- Analyzer confirmed R8 full mode and optimized resources, with an exact DEX checksum match against the embedded R8 metadata.
- The bundle embeds `BUNDLE-METADATA/com.android.tools/r8.json` and `BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map`.

The local Gradle bundle is `app/build/outputs/bundle/release/app-release.aab`. It is unsigned because release signing credentials are not configured in Gradle. Use Android Studio's Generate Signed Bundle workflow with the existing release/upload key. Verify a unique versionCode before uploading; this change does not increment versionCode or publish a release. Do not upload the older artifact under `app/release` by mistake. The console warning for the earlier uploaded release will not change until an optimized signed release is uploaded and analyzed by Play.

Retain `app/build/outputs/mapping/release/mapping.txt` for crash deobfuscation, alongside the corresponding release artifact. Smoke-test the signed optimized build on an internal track, especially Google sign-in, restored sessions, tenant/landlord data, documents and push registration/delivery/taps, before production rollout.

References: [Enable R8 optimization](https://developer.android.com/topic/performance/app-optimization/enable-app-optimization), [DEX code optimization metrics](https://developer.android.com/google/play/vitals/code-optimization).
