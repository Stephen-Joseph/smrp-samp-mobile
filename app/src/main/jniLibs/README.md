# Native SA-MP Libraries

`app/build.gradle.kts` (`fetchNativeLibs` task before `preBuild`) automatically creates `arm64-v8a/` and `armeabi-v7a/` and downloads missing `.so` files from your configured URLs:

- `app/src/main/jniLibs/arm64-v8a/libGTASA.so`
- `app/src/main/jniLibs/arm64-v8a/libsamp.so`
- `app/src/main/jniLibs/armeabi-v7a/libGTASA.so`
- `app/src/main/jniLibs/armeabi-v7a/libsamp.so`

When bundled, `com.rockstargames.gtasa.GTASA` loads optional companion libraries followed by `System.loadLibrary("GTASA")` and `System.loadLibrary("samp")`.
