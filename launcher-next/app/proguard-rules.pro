# Log.v/Log.d вырезаются из release (AC-102); Log.i/w/e остаются.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

# AGP 9 / R8 строже к отсутствующим классам; их тянут Compose/activity (stack-spike.md, находка 1).
-dontwarn androidx.window.extensions.**
-dontwarn androidx.window.sidecar.**

# kotlinx-coroutines-android ссылается на аннотацию androidx.annotation.VisibleForTesting, которой нет в classpath (аннотация времени компиляции, на выполнение не влияет).
-dontwarn androidx.annotation.VisibleForTesting
