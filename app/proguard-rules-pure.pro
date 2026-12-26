# ProGuard / R8 rules for the manga-only `pure` flavor.
# Preserves all JAR (Kototoro/Kotatsu/Tsuki) and Mihon manga extension ABIs plus
# Pure runtime essentials, while dropping Cloudstream, Aniyomi, IReader, Tsundoku,
# LNReader, Legado, TVBox, NewPipe, jlibtorrent, Nostr, AI/OCR/SR, and broad
# Compose/AndroidX/Fragment/kotlin-reflect keep rules.

-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
	public static void checkExpressionValueIsNotNull(...);
	public static void checkNotNullExpressionValue(...);
	public static void checkReturnedValueIsNotNull(...);
	public static void checkFieldIsNotNull(...);
	public static void checkParameterIsNotNull(...);
	public static void checkNotNullParameter(...);
}

# Keep warning and error diagnostics in optimized builds, but remove verbose,
# debug, and info logs together with their message construction.
-maximumremovedandroidloglevel 4

-assumenosideeffects class java.io.PrintStream {
	public void print(...);
	public void println(...);
}
-assumenosideeffects class java.lang.Throwable {
	public void printStackTrace();
}

-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn com.google.j2objc.annotations.**
-dontwarn coil3.PlatformContext
-dontwarn com.google.re2j.**
-dontwarn rx.**
-dontwarn io.reactivex.**
-dontwarn okio.**
-dontwarn okhttp3.**
-dontwarn dalvik.system.**
-dontwarn kotlin.**
-dontwarn kotlinx.coroutines.**
-dontwarn org.mozilla.javascript.**
-dontwarn org.mozilla.classfile.**
-dontwarn io.ktor.**
-dontwarn org.schabi.newpipe.extractor.**
-dontwarn com.grack.nanojson.**
-dontwarn com.fasterxml.jackson.**
-dontwarn me.xdrop.fuzzywuzzy.**
-dontwarn me.xdrop.diffutils.**
-dontwarn java.awt.**
-dontwarn java.lang.management.**
-dontwarn javax.imageio.**
-dontwarn javax.sound.**
-dontwarn javax.tools.**

# Keep attributes needed for reflection, serialization, and readable crash traces.
-keepattributes SourceFile,LineNumberTable
-keepattributes Signature
-keepattributes Annotation
-keepattributes InnerClasses
-keepattributes EnclosingMethod
-keepattributes RuntimeVisibleAnnotations
-keepattributes RuntimeVisibleParameterAnnotations
-keepattributes AnnotationDefault

# Pure runtime essentials
-keep class org.skepsun.kototoro.core.exceptions.* { *; }
-keep class org.skepsun.kototoro.core.prefs.ScreenshotsPolicy { *; }
-keep class org.skepsun.kototoro.core.prefs.ProgressIndicatorMode { *; }
-keep class org.skepsun.kototoro.core.prefs.ListMode { *; }

-keep class org.acra.security.NoKeyStoreFactory { *; }
-keep class org.acra.config.DefaultRetryPolicy { *; }
-keep class org.acra.attachment.DefaultAttachmentProvider { *; }
-keep class org.acra.sender.JobSenderService

# Bangumi tracking discovery – prevent R8 from stripping HTML-parsing code paths
-keep class org.skepsun.kototoro.scrobbling.bangumi.data.BangumiRepository { *; }
-keep class org.skepsun.kototoro.tracking.discovery.** { *; }

# zstd-kmp resolves these classes from native code via JNI FindClass.
-keep class com.squareup.zstd.** { *; }
-keep interface com.squareup.zstd.** { *; }

# Workaround for NoSuchFieldError on buggy API 26-28 OEM ROMs missing Java 8 UnicodeBlock extensions.
-dontwarn java.lang.Character$UnicodeBlock
-keepclassmembers class * {
    java.lang.Character$UnicodeBlock CJK_UNIFIED_IDEOGRAPHS*;
}

# LAN PAKE JNI entry points and socket callbacks are referenced by exact string names.
-keep,allowoptimization class org.skepsun.kototoro.core.library.LanPakeNative {
    native <methods>;
}
-keepclassmembers class org.skepsun.kototoro.core.library.LanPakeSocketIo {
    int sendBytes(byte[]);
    int receiveBytes(byte[]);
}

# Mihon Manga Extension ABI
-keep class eu.kanade.tachiyomi.** { *; }
-keep interface eu.kanade.tachiyomi.** { *; }
-keepclassmembers class eu.kanade.tachiyomi.** {
    public <init>(...);
    public protected *;
}

-keep class org.skepsun.kototoro.mihon.** { *; }
-keepclassmembers class org.skepsun.kototoro.mihon.** {
    public <init>(...);
    public protected *;
}
-keep class org.skepsun.kototoro.mihon.util.ChildFirstPathClassLoader { *; }
-keep class org.skepsun.kototoro.mihon.compat.** { *; }

# Injekt dependency injection (used by Mihon extensions via injectLazy)
-keep class uy.kohesive.injekt.** { *; }
-keep interface uy.kohesive.injekt.** { *; }
-keepclassmembers class uy.kohesive.injekt.** {
    public <init>(...);
    public protected *;
}

# RxJava 1/2/3 (used by Mihon extensions)
-keep class rx.** { *; }
-keep interface rx.** { *; }
-keep class io.reactivex.** { *; }
-keep interface io.reactivex.** { *; }

# OkHttp and Okio (used by Mihon and JAR extensions)
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }
-keepclassmembers class okhttp3.** {
    public <init>(...);
}
-keep class okio.** { *; }
-keep interface okio.** { *; }

# Jsoup (used by ParsedHttpSource and JAR parsers)
-keep class org.jsoup.** { *; }
-keepclassmembers class org.jsoup.** {
    public <init>(...);
}

# Gson (used by some Mihon extensions)
-keep class com.google.gson.** { *; }

# kotlinx.serialization (used by extensions and app models)
-keep class kotlinx.serialization.** { *; }
-keepclassmembers class kotlinx.serialization.** { *; }
-keepclasseswithmembers class * {
    @kotlinx.serialization.Serializable <methods>;
}
-keepclassmembers @kotlinx.serialization.Serializable class * {
    *** Companion;
}
-keepclassmembers class **$$serializer {
    *** INSTANCE;
}

# Dalvik ClassLoader (used by ChildFirstPathClassLoader / JarExtensionLoader)
-keep class dalvik.system.** { *; }

# Application & SharedPreferences (Injekt / ConfigurableSource)
-keep class android.app.Application { *; }
-keepclassmembers class * extends android.app.Application {
    public <init>(...);
}
-keep class android.content.SharedPreferences { *; }
-keep interface android.content.SharedPreferences$** { *; }

# Kotlin stdlib for Mihon/JAR extensions, excluding kotlin-reflect internals (~1,800+ classes)
-keep class !kotlin.reflect.jvm.internal.**, kotlin.** { *; }
-keep interface !kotlin.reflect.jvm.internal.**, kotlin.** { *; }

# Kotlin coroutines (used by extensions-lib 1.5+)
-keep class kotlinx.coroutines.** { *; }

# AndroidX Preference (ConfigurableSource uses it to setup extension settings)
-keep class androidx.preference.** { *; }
-keep interface androidx.preference.** { *; }
-keepclassmembers class androidx.preference.** {
    public <init>(...);
    public protected *;
}

# AndroidX Collection (JAR plugins may reference SparseArrayCompat and other collections)
-keep class androidx.collection.** { *; }
-keep interface androidx.collection.** { *; }

# JAR Extension Parser APIs (Kototoro / Kotatsu)
-keep class org.skepsun.kototoro.parsers.** { *; }
-keep interface org.skepsun.kototoro.parsers.** { *; }
-keep @interface org.skepsun.kototoro.parsers.** { *; }
-keepclassmembers class org.skepsun.kototoro.parsers.** {
    public <init>(...);
    public protected *;
}

-keep class org.skepsun.kototoro.core.parser.** { *; }
-keep interface org.skepsun.kototoro.core.parser.** { *; }
-keepclassmembers class org.skepsun.kototoro.core.parser.** {
    public <init>(...);
    public protected *;
}

-keep class org.koitharu.kotatsu.parsers.** { *; }
-keep interface org.koitharu.kotatsu.parsers.** { *; }
-keep @interface org.koitharu.kotatsu.parsers.** { *; }
-keepclassmembers class org.koitharu.kotatsu.parsers.** {
    public <init>(...);
    public protected *;
}

-keep class org.koitharu.kotatsu.core.parser.** { *; }
-keep interface org.koitharu.kotatsu.core.parser.** { *; }
-keepclassmembers class org.koitharu.kotatsu.core.parser.** {
    public <init>(...);
    public protected *;
}

# Tsuki (UMA / Usagi plugin runtime ABI) — keep without allowoptimization so plugin subclasses never hit LinkageError
-keep class tsuki.** { *; }
-keep interface tsuki.** { *; }
-keep @interface tsuki.** { *; }
-keepclassmembers class tsuki.** {
    public <init>(...);
    public protected *;
}
