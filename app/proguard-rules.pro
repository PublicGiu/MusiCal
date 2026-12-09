# Proguard / R8 rules for MusiCal (Android 16 / API 36)
# AndroidX Media3, Room (KSP), Coil, OkHttp e Kotlin Coroutines includono già
# le proprie consumer rules negli AAR: evitare wildcard package-wide consente a R8
# di rimuovere codice morto (es. renderer video/DASH/HLS non usati) e ottimizzare l'APK.

# --- Audio Tagging (jaudiotagger) ---
# Sopprime riferimenti Java Desktop AWT/ImageIO assenti su Android
-dontwarn java.awt.**
-dontwarn javax.imageio.**
-dontwarn org.jaudiotagger.**
# Frame ID3v2 istanziati via Class.forName("org.jaudiotagger.tag.id3.framebody.FrameBody" + id)
-keep class org.jaudiotagger.tag.id3.framebody.** { <init>(...); }
# Tipi dati, frame/tag ID3 e Lyrics3 clonati via reflection da ID3Tags.copyObject(...)
# (obj.getClass().getConstructor(obj.getClass()).newInstance(obj))
-keep class org.jaudiotagger.tag.datatype.** { <init>(...); }
-keep class org.jaudiotagger.tag.id3.** { <init>(...); }
-keep class org.jaudiotagger.tag.lyrics3.** { <init>(...); }
# ASF chunk readers istanziati via reflection in ChunkContainerReader
-keep class org.jaudiotagger.audio.asf.io.** { <init>(...); }
