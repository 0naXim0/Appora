# Appora 1.0.0 release

- Package: `com.appora.app`
- Version name: `1.0.0`
- Version code: `16`
- Minimum Android: 10 (API 29)
- Target Android: 15 (API 35)
- ABI: arm64-v8a

The public APK is distributed through the GitHub release. Private signing material is not stored in this repository. Future releases must use the preserved Appora release keystore so updates remain install-compatible.

## Build

Place a private `keystore.properties` file and `appora-release.jks` at the project root, then run:

```bash
./gradlew testReleaseUnitTest assembleRelease
```
