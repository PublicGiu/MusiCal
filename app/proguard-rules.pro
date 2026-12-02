# Proguard / R8 rules for MusiCal (Android 16 / API 36)
# AndroidX Media3, Room (KSP), Coil, OkHttp e Kotlin Coroutines includono già
# le proprie consumer rules negli AAR: evitare wildcard package-wide consente a R8
# di rimuovere codice morto (es. renderer video/DASH/HLS non usati) e ottimizzare l'APK.

# --- Audio Tagging (jaudiotagger) ---
# Sopprime riferimenti Java Desktop AWT/ImageIO assenti su Android e preserva
# i frame ID3v2 istanziati via Class.forName(...)
-dontwarn java.awt.**
-dontwarn javax.imageio.**
-dontwarn org.jaudiotagger.**
-keep class org.jaudiotagger.tag.id3.framebody.** { <init>(...); }
