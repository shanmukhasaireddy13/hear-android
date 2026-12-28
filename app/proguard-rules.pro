# Libraries in use ship their own R8 rules (Media3, OkHttp, Coil, coroutines and
# kotlinx.serialization); the app needs no keeps of its own. R8 runs in full mode (the
# default since AGP 8). The mapping file for reading a release stack trace is
# app/build/outputs/mapping/release/mapping.txt: keep it with each release.

# Release builds carry no debug or verbose logging: the calls (and the strings they build)
# are removed. Warnings stay; they never hold a URL (see PlaybackService.redact).
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
