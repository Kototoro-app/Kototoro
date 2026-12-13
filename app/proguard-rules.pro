-optimizationpasses 8
-dontobfuscate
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

# Legacy debug output still exists in a few integration paths. Treat console
# writes and no-argument stack traces as debug-only so R8 can remove them from
# release/nightly builds. Crash reports written through PrintWriter are not
# affected by these rules.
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

-keep class org.skepsun.kototoro.settings.NotificationSettingsLegacyFragment
-keep class org.skepsun.kototoro.settings.about.changelog.ChangelogFragment

# Preference XML and FragmentManager may instantiate fragments by class name.
# Keep all Fragment classes in the app to avoid release-only ClassNotFoundException.
-keep class org.skepsun.kototoro.**Fragment { *; }

-keep class org.skepsun.kototoro.core.exceptions.* { *; }
-keep class org.skepsun.kototoro.core.prefs.ScreenshotsPolicy { *; }
# Shared progress preference enum replaces its former Android @Keep annotation.
-keep class org.skepsun.kototoro.core.prefs.ProgressIndicatorMode { *; }
# Shared list display mode enum (core-ui), stored by name in the preferences.
-keep class org.skepsun.kototoro.core.prefs.ListMode { *; }
-keep class org.skepsun.kototoro.backups.ui.periodical.PeriodicalBackupSettingsFragment { *; }
-keep class org.jsoup.parser.Tag
-keep class org.jsoup.internal.StringUtil

-keep class org.acra.security.NoKeyStoreFactory { *; }
-keep class org.acra.config.DefaultRetryPolicy { *; }
-keep class org.acra.attachment.DefaultAttachmentProvider { *; }
-keep class org.acra.sender.JobSenderService

# Rhino JavaScript engine
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.mozilla.classfile.**

# Mihon / Aniyomi Extension Support
# Extensions are separate APKs that depend on these classes in the host app.
# If they are stripped or renamed, extensions will fail to load or crash.

# Keep attributes needed for reflection and serialization
-keepattributes Signature
-keepattributes Annotation
-keepattributes InnerClasses
-keepattributes EnclosingMethod
-keepattributes RuntimeVisibleAnnotations
-keepattributes RuntimeVisibleParameterAnnotations
-keepattributes AnnotationDefault

# Tachiyomi / Mihon API classes - keep everything including constructors
-keep class eu.kanade.tachiyomi.** { *; }
-keep interface eu.kanade.tachiyomi.** { *; }
-keepclassmembers class eu.kanade.tachiyomi.** {
    public <init>(...);
    public protected *;
}

# QuickJS compat classes for extensions
-keep class app.cash.quickjs.** { *; }
-keep interface app.cash.quickjs.** { *; }
-keepclassmembers class app.cash.quickjs.** {
    public <init>(...);
    public protected *;
}

# Dokar QuickJS (underlying engine or native requests)
-keep class com.dokar.quickjs.** { *; }
-keep interface com.dokar.quickjs.** { *; }
-keepclassmembers class com.dokar.quickjs.** {
    public <init>(...);
    public protected *;
}

# Injekt dependency injection (used by extensions via injectLazy)
-keep class uy.kohesive.injekt.** { *; }
-keep interface uy.kohesive.injekt.** { *; }
-keepclassmembers class uy.kohesive.injekt.** {
    public <init>(...);
    public protected *;
}

# RxJava (used by legacy extension API)
-keep class rx.** { *; }
-keep interface rx.** { *; }
-dontwarn rx.**

# OkHttp and Okio are used by extensions
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }
-keepclassmembers class okhttp3.** {
    public <init>(...);
}
-keep class okio.** { *; }
-keep interface okio.** { *; }
-dontwarn okio.**
-dontwarn okhttp3.**

# zstd-kmp resolves these classes from native code via JNI FindClass.
-keep class com.squareup.zstd.** { *; }
-keep interface com.squareup.zstd.** { *; }

# secp256k1-kmp builds the Android loader name dynamically and calls load() via reflection.
-keep class fr.acinq.secp256k1.jni.NativeSecp256k1AndroidLoader {
    public static fr.acinq.secp256k1.Secp256k1 load();
}

# The secp256k1 native library constructs this exception via JNI.
-keep class fr.acinq.secp256k1.Secp256k1Exception {
    public <init>(java.lang.String);
}

# FrostWire jlibtorrent is a SWIG-generated Java/JNI binding. The native
# library resolves classes and native method names at runtime, and SWIG
# director callbacks can call back into Java without a static reference that
# R8 can see. Keep both the public facade and the generated binding package.
-keep class com.frostwire.jlibtorrent.** { *; }
-keep interface com.frostwire.jlibtorrent.** { *; }

# Keep the Mihon / Aniyomi bridge and model classes - preserve constructors for reflection
-keep class org.skepsun.kototoro.mihon.** { *; }
-keepclassmembers class org.skepsun.kototoro.mihon.** {
    public <init>(...);
    public protected *;
}
-keep class org.skepsun.kototoro.mihon.util.ChildFirstPathClassLoader { *; }
-keep class org.skepsun.kototoro.mihon.compat.** { *; }

-keep class org.skepsun.kototoro.aniyomi.** { *; }
-keepclassmembers class org.skepsun.kototoro.aniyomi.** {
    public <init>(...);
    public protected *;
}
-keep class org.skepsun.kototoro.aniyomi.util.ChildFirstPathClassLoader { *; }
-keep class org.skepsun.kototoro.aniyomi.compat.** { *; }

# IReader API classes
-keep class ireader.** { *; }
-keep interface ireader.** { *; }
-keepclassmembers class ireader.** {
    public <init>(...);
    public protected *;
}

# Tsundoku novel extension support
# Tsundoku extensions are Tachiyomi-ABI novel APKs (eu.kanade.tachiyomi.** kept
# above). The host bridge and model classes must survive shrinking so the
# runtime keeps the same surface the other ecosystems (mihon/aniyomi/ireader)
# get; TsundokuNovelSource is recreated from stored identity keys and its
# members are reached through ContentSource/interface dispatch.
-keep class org.skepsun.kototoro.tsundoku.** { *; }
-keepclassmembers class org.skepsun.kototoro.tsundoku.** {
    public <init>(...);
    public protected *;
}

# Kototoro IReader bridge classes
-keep class org.skepsun.kototoro.ireader.** { *; }
-keepclassmembers class org.skepsun.kototoro.ireader.** {
    public <init>(...);
    public protected *;
}

# Jsoup (used by ParsedHttpSource)
-keep class org.jsoup.** { *; }
-keepclassmembers class org.jsoup.** {
    public <init>(...);
}
-dontwarn com.google.re2j.**

# Gson (some extensions may use it)
-keep class com.google.gson.** { *; }

# kotlinx.serialization (used by some extensions)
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

# Dalvik ClassLoader (used by ChildFirstPathClassLoader)
-keep class dalvik.system.** { *; }
-dontwarn dalvik.system.**

# Application class (Injekt injects Application instances)
-keep class android.app.Application { *; }
-keepclassmembers class * extends android.app.Application {
    public <init>(...);
}

# SharedPreferences (ConfigurableSource uses it)
-keep class android.content.SharedPreferences { *; }
-keep interface android.content.SharedPreferences$** { *; }

# Kotlin stdlib - essential classes needed by Mihon extensions
# Extensions use kotlin.Lazy, kotlin.LazyKt, etc. for lazy initialization
-keep class kotlin.** { *; }
-keep interface kotlin.** { *; }
-dontwarn kotlin.**

# Specifically keep LazyKt and related classes
-keep class kotlin.LazyKt { *; }
-keep class kotlin.LazyKt__LazyJVMKt { *; }
-keep class kotlin.LazyKt__LazyKt { *; }
-keep class kotlin.SynchronizedLazyImpl { *; }
-keep class kotlin.UnsafeLazyImpl { *; }


# Kotlin reflection (some extensions may use it)
-keep class kotlin.reflect.** { *; }
-dontwarn kotlin.reflect.**

# Kotlin coroutines (used by extensions-lib 1.5+)
-keep class kotlinx.coroutines.** { *; }
-dontwarn kotlinx.coroutines.**

# AndroidX Preference (ConfigurableSource uses it to setup settings screen)
-keep class androidx.preference.** { *; }
-keep interface androidx.preference.** { *; }
-keepclassmembers class androidx.preference.** {
    public <init>(...);
    public protected *;
}

# RxJava 2/3 (used by newer extension APIs)
-keep class io.reactivex.** { *; }
-keep interface io.reactivex.** { *; }
-dontwarn io.reactivex.**

# TVBox jar runtime classes loaded via reflection / DexClassLoader
-keep class com.github.catvod.** { *; }
-keep class com.github.tvbox.osc.** { *; }
# TVBox spiders may access ZXing dynamically through DexClassLoader.
-keep class com.google.zxing.** { *; }

# Bangumi tracking discovery – prevent R8 from stripping HTML-parsing code paths
-keep class org.skepsun.kototoro.scrobbling.bangumi.data.BangumiRepository { *; }
-keep class org.skepsun.kototoro.tracking.discovery.** { *; }

# IReader Extension Support
# IReader extensions are separate APKs. ChildFirstPathClassLoader delegates
# ireader.core.* to the parent (host app) ClassLoader, so these classes must
# be preserved. The bridge classes use reflection to instantiate sources.
-keep class ireader.core.** { *; }
-keep interface ireader.core.** { *; }
-keepclassmembers class ireader.core.** {
    public <init>(...);
    public protected *;
}

# Keep the IReader bridge and model classes
-keep class org.skepsun.kototoro.ireader.** { *; }
-keepclassmembers class org.skepsun.kototoro.ireader.** {
    public <init>(...);
    public protected *;
}

# LNReader Plugin Support
# LNReader uses QuickJS-kt to execute JS plugins. The bridge and model classes
# must be preserved for serialization and reflection.
-keep class org.skepsun.kototoro.core.lnreader.** { *; }
-keepclassmembers class org.skepsun.kototoro.core.lnreader.** {
    public <init>(...);
    public protected *;
}

# Ksoup (com.fleeksoft.ksoup) - used by IReader extensions at runtime.
# The host app bundles ksoup via io.github.ireaderorg:source-api, but R8 may strip
# methods that the host doesn't directly reference. Extensions call these methods
# via the shared ClassLoader, so all members must be preserved.
-keep class com.fleeksoft.ksoup.** { *; }
-keep interface com.fleeksoft.ksoup.** { *; }
-keepclassmembers class com.fleeksoft.ksoup.** {
    public <init>(...);
    public protected *;
}

# Ktor is used heavily by IReader extensions
-keep class io.ktor.** { *; }
-keep interface io.ktor.** { *; }
-keepclassmembers class io.ktor.** {
    public <init>(...);
    public protected *;
}
-dontwarn io.ktor.**

# NewPipeExtractor (issue #608)
# YouTube cs3 plugins link straight against it, as the official Cloudstream app bundles it, and subclass its
# extractors (`object : YoutubeStreamExtractor(...)`), so its whole API stays as published. nanojson is its JSON layer.
-keep class org.schabi.newpipe.extractor.** { *; }
-keep interface org.schabi.newpipe.extractor.** { *; }
-keep class com.grack.nanojson.** { *; }
-dontwarn org.schabi.newpipe.extractor.**
-dontwarn com.grack.nanojson.**

# Cloudstream runtime API
# Cloudstream cs3 plugins are loaded dynamically via DexClassLoader and depend on
# the host app's bundled runtime packages. Even with -dontobfuscate enabled,
# R8 can still strip classes/members not referenced directly by the host app.
# Keep only the runtime surface used by plugins and the host integration, not the full Cloudstream app shell.
-keep class com.lagradost.cloudstream3.** { *; }
-keep interface com.lagradost.cloudstream3.** { *; }
-keep class com.lagradost.cloudstream3.MainAPI { *; }
-keep class com.lagradost.cloudstream3.MainAPI$Companion { *; }
-keep class com.lagradost.cloudstream3.MainAPIKt { *; }
-keep class com.lagradost.cloudstream3.MainActivityKt { *; }
-keep class com.lagradost.cloudstream3.APIHolder { *; }
-keep class com.lagradost.cloudstream3.Prerelease { *; }
-keep class com.lagradost.cloudstream3.ProviderType { *; }
-keep class com.lagradost.cloudstream3.VPNStatus { *; }
-keep class com.lagradost.cloudstream3.TvType { *; }
-keep class com.lagradost.cloudstream3.DubStatus { *; }
-keep class com.lagradost.cloudstream3.Score { *; }
-keep class com.lagradost.cloudstream3.Tracker { *; }
-keep class com.lagradost.cloudstream3.TrackerType { *; }
-keep class com.lagradost.cloudstream3.ProvidersInfoJson { *; }
-keep class com.lagradost.cloudstream3.SettingsJson { *; }
-keep class com.lagradost.cloudstream3.MainPageData { *; }
-keep class com.lagradost.cloudstream3.MainPageRequest { *; }
-keep class com.lagradost.cloudstream3.HomePageList { *; }
-keep class com.lagradost.cloudstream3.HomePageResponse { *; }
-keep class com.lagradost.cloudstream3.SearchResponse { *; }
-keep class com.lagradost.cloudstream3.SearchResponseList { *; }
-keep class com.lagradost.cloudstream3.SearchQuality { *; }
-keep class com.lagradost.cloudstream3.MovieSearchResponse { *; }
-keep class com.lagradost.cloudstream3.TvSeriesSearchResponse { *; }
-keep class com.lagradost.cloudstream3.AnimeSearchResponse { *; }
-keep class com.lagradost.cloudstream3.LiveSearchResponse { *; }
-keep class com.lagradost.cloudstream3.LoadResponse { *; }
-keep class com.lagradost.cloudstream3.MovieLoadResponse { *; }
-keep class com.lagradost.cloudstream3.TvSeriesLoadResponse { *; }
-keep class com.lagradost.cloudstream3.AnimeLoadResponse { *; }
-keep class com.lagradost.cloudstream3.LiveStreamLoadResponse { *; }
-keep class com.lagradost.cloudstream3.TorrentLoadResponse { *; }
-keep class com.lagradost.cloudstream3.TorrentSearchResponse { *; }
-keep class com.lagradost.cloudstream3.Episode { *; }
-keep class com.lagradost.cloudstream3.EpisodeResponse { *; }
-keep class com.lagradost.cloudstream3.SeasonData { *; }
-keep class com.lagradost.cloudstream3.SubtitleFile { *; }
-keep class com.lagradost.cloudstream3.AudioFile { *; }
-keep class com.lagradost.cloudstream3.Actor { *; }
-keep class com.lagradost.cloudstream3.ActorData { *; }
-keep class com.lagradost.cloudstream3.ActorRole { *; }
-keep class com.lagradost.cloudstream3.ErrorLoadingException { *; }
-keep class com.lagradost.cloudstream3.syncproviders.SyncIdName { *; }
-keep class com.lagradost.cloudstream3.plugins.BasePlugin { *; }
-keep class com.lagradost.cloudstream3.plugins.BasePluginKt { *; }
-keep class com.lagradost.cloudstream3.plugins.Plugin { *; }
-keep class com.lagradost.cloudstream3.plugins.CloudstreamPlugin { *; }
-keep class com.lagradost.cloudstream3.plugins.PluginData { *; }
-keep class com.lagradost.cloudstream3.plugins.SitePlugin { *; }
-keep class com.lagradost.cloudstream3.utils.ExtractorApi { *; }
-keep class com.lagradost.cloudstream3.utils.ExtractorApiKt { *; }
-keep class com.lagradost.cloudstream3.utils.ExtractorLink { *; }
-keep class com.lagradost.cloudstream3.utils.DrmExtractorLink { *; }
-keep class com.lagradost.cloudstream3.utils.ExtractorLinkPlayList { *; }
-keep class com.lagradost.cloudstream3.utils.ExtractorLinkType { *; }
-keep class com.lagradost.cloudstream3.utils.DataStore { *; }
-keep class com.lagradost.cloudstream3.utils.DataStoreKt { *; }
-keep class com.lagradost.cloudstream3.utils.Editor { *; }
-keep class com.lagradost.cloudstream3.utils.PreferenceDelegate { *; }
-keep class com.lagradost.cloudstream3.utils.HlsPlaylistParser { *; }
-keep class com.lagradost.cloudstream3.utils.M3u8Helper { *; }
-keep class com.lagradost.cloudstream3.utils.M3u8Helper2 { *; }
-keep class com.lagradost.cloudstream3.utils.Qualities { *; }
-keep class com.lagradost.cloudstream3.utils.ShortLink { *; }
-keep class com.lagradost.cloudstream3.utils.SubtitleHelper { *; }
-keep class com.lagradost.cloudstream3.utils.SubtitleHelperKt { *; }
-keep class com.lagradost.cloudstream3.utils.SubtitleUtils { *; }
-keep class com.lagradost.cloudstream3.utils.AppUtils { *; }
-keep class com.lagradost.cloudstream3.utils.Coroutines { *; }
-keep class com.lagradost.cloudstream3.utils.Coroutines_jvmKt { *; }
-keep class com.lagradost.cloudstream3.utils.StringUtils { *; }
-keep class com.lagradost.cloudstream3.network.** { *; }
-keep class com.lagradost.cloudstream3.extractors.** { *; }
-keepclassmembers class com.lagradost.cloudstream3.MainAPI {
    public <init>(...);
    public protected *;
}
-keepclassmembers class com.lagradost.cloudstream3.plugins.BasePlugin {
    public <init>(...);
    public protected *;
}
-keepclassmembers class com.lagradost.cloudstream3.plugins.Plugin {
    public <init>(...);
    public protected *;
}
-keepclassmembers class com.lagradost.cloudstream3.utils.ExtractorApi {
    public <init>(...);
    public protected *;
}
-keepclassmembers class com.lagradost.cloudstream3.extractors.** {
    public <init>(...);
    public protected *;
}

-keep class com.lagradost.api.** { *; }
-keep interface com.lagradost.api.** { *; }
-keepclassmembers class com.lagradost.api.** {
    public <init>(...);
    public protected *;
}

-keep class com.lagradost.nicehttp.** { *; }
-keep interface com.lagradost.nicehttp.** { *; }
-keepclassmembers class com.lagradost.nicehttp.** {
    public <init>(...);
    public protected *;
}

# Cloudstream extra dependencies used at runtime by the bundled prerelease jar
# and some cs3 plugins.
-keep class com.fasterxml.jackson.** { *; }
-keep interface com.fasterxml.jackson.** { *; }
-dontwarn com.fasterxml.jackson.**

-keep class me.xdrop.fuzzywuzzy.** { *; }
-keep class me.xdrop.diffutils.** { *; }
-dontwarn me.xdrop.fuzzywuzzy.**
-dontwarn me.xdrop.diffutils.**

# TTS Models (TtsHttpConfig serialized with Gson for Legado JSON payload)
-keep class org.skepsun.kototoro.reader.novel.tts.model.** { *; }

# JAR Extension Parser APIs (Kototoro / Kotatsu)
# Required because JarExtensionLoader resolves classes via string reflection against the parent ClassLoader.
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

# Tsuki (UMA / Usagi plugin runtime ABI)
# UMA plugins (e.g. InvalidDavid/UMA uma.jar) are separate JARs loaded via
# JarExtensionLoader/DexClassLoader and compiled against Tsuki. The host
# provides the Tsuki runtime classes (tsuki.core.AbstractMangaParser, etc.).
# Tsuki's own shrink rules use "-keep,allowoptimization", which lets R8
# finalize methods in release/nightly builds; a plugin subclass overriding such
# a method then fails at load time with:
#   LinkageError: Method ... overrides final method in class Ltsuki/core/AbstractMangaParser;
# The stricter rules below (no allowoptimization) win when merged with the
# library rule, so R8 must not optimize this ABI.
-keep class tsuki.** { *; }
-keep interface tsuki.** { *; }
-keep @interface tsuki.** { *; }
-keepclassmembers class tsuki.** {
    public <init>(...);
    public protected *;
}

# AndroidX Collection - JAR plugins may reference SparseArrayCompat and other collection classes.
# R8 may strip these if the host app no longer directly uses them, but runtime-loaded JARs still need them.
-keep class androidx.collection.** { *; }
-keep interface androidx.collection.** { *; }

# AndroidX Fragment & AppCompat - Cloudstream cs3 plugins and external extension JARs
# are compiled against AndroidX and loaded via DexClassLoader at runtime.
# R8 may strip classes or methods (such as FragmentManager.getFragments()) if the
# host Compose UI does not directly reference them, causing NoSuchMethodError in plugins (#532).
-keep class androidx.fragment.app.** { *; }
-keep interface androidx.fragment.app.** { *; }
-keep class androidx.appcompat.app.** { *; }
-keep interface androidx.appcompat.app.** { *; }
# Lifecycle too: plugins read LiveData of the Cloudstream models Kototoro stands in for (HomeViewModel), make them
# with ViewModelProvider and launch in lifecycleScope; Coil's request builder for the images in their screens.
-keep class androidx.lifecycle.** { *; }
-keep interface androidx.lifecycle.** { *; }
-keep class coil3.request.ImageRequest** { *; }
# Compose too: plugin settings screens are written in it (Phisher's StreamPlay) and link to whatever the host
# ships, since Cloudstream does not shrink. A missing class only fails once the dialog is created, where
# CloudstreamPluginGuard drops the error, so tapping "Extension settings" did nothing (#854). Material icons are
# left out for their size.
-keep class androidx.compose.animation.** { *; }
-keep class androidx.compose.foundation.** { *; }
-keep class androidx.compose.material3.** { *; }
-keep class androidx.compose.runtime.** { *; }
-keep class androidx.compose.ui.** { *; }
-keep class androidx.activity.compose.** { *; }
# The same screens' window insets and bottom sheets.
-keep class androidx.core.view.ViewCompat { *; }
-keep class androidx.core.view.WindowInsetsCompat** { *; }
-keep class com.google.android.material.bottomsheet.** { *; }
-keep class com.google.android.material.R$id { *; }


# ML Kit text recognition: native code calls back into these classes by name, and the recognizer's
# internals are null (NullPointerException in recognizer.process) when R8 shrinks or rewrites them.
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_** { *; }

# ONNX Runtime JNI classes
-keep class ai.onnxruntime.** { *; }

# Google LiteRT (TFLite) JNI classes

# RealCUGAN Engine JNI classes
-keep class com.akari.realcugan_ncnn_android.** { *; }
-keep class RealCUGANOption { *; }
-keep class ModelName { *; }

# Workaround for NoSuchFieldError on buggy API 26-28 OEM ROMs missing Java 8 UnicodeBlock extensions.
# This prevents R8 from aggressively outlining the field or removing guarding try-catch blocks.
-dontwarn java.lang.Character$UnicodeBlock
-keepclassmembers class * {
    java.lang.Character$UnicodeBlock CJK_UNIFIED_IDEOGRAPHS*;
}
-keep,allowshrinking,allowobfuscation class com.equationl.** { *; }
-keep,allowshrinking,allowobfuscation class ai.djl.** { *; }
-keep,allowshrinking,allowobfuscation class ai.onnxruntime.** { *; }


# Deep Java Library (DJL) tokenizers and sentencepiece
-keep class ai.djl.** { *; }
-dontwarn java.awt.**
-dontwarn java.lang.management.**
-dontwarn javax.imageio.**
-dontwarn javax.sound.**
-dontwarn javax.tools.**

# LAN PAKE JNI entry points and socket callbacks are referenced by exact string names.
-keep,allowoptimization class org.skepsun.kototoro.core.library.LanPakeNative {
    native <methods>;
}
-keepclassmembers class org.skepsun.kototoro.core.library.LanPakeSocketIo {
    int sendBytes(byte[]);
    int receiveBytes(byte[]);
}
