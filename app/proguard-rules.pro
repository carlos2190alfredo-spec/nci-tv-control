-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**

# Sin trazas de depuración en la versión publicada.
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
