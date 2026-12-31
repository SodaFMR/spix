# Framework-only app; R8 defaults are enough. Keep the accessibility service entry point
# (referenced from the manifest, kept automatically) and strip Kotlin null-check messages.
-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    static void checkParameterIsNotNull(...);
    static void checkNotNullParameter(...);
}
