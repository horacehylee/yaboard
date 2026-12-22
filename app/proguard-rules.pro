# Framework IME entry points are referenced from the manifest; keep the service.
-keep class com.horace.yaboard.ImeService { *; }

# sherpa-onnx JNI reads config and result fields by exact name via GetFieldID.
# R8 renaming produces "Failed to get field ID for decoder" at voice start;
# the AAR's consumer proguard.txt is empty, so the keep rule lives here.
-keep class com.k2fsa.sherpa.onnx.** { *; }

# Strip debug logging from release builds.
-assumenosideeffects class android.util.Log {
    public static int d(...);
}
