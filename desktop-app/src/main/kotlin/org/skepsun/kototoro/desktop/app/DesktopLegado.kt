package org.skepsun.kototoro.desktop.app

import okhttp3.OkHttpClient
import org.skepsun.kototoro.core.javascript.LegadoBrowserMessage
import org.skepsun.kototoro.core.model.jsonsource.LegadoBookSource
import org.skepsun.kototoro.core.parser.legado.runtime.LegadoHttpExecutor
import org.skepsun.kototoro.core.parser.legado.runtime.LegadoVariableStore
import org.skepsun.kototoro.core.source.SourcePreferences
import org.skepsun.kototoro.legado.host.LegadoHostScriptPlatform
import org.skepsun.kototoro.legado.host.LegadoHostSource
import org.skepsun.kototoro.legado.host.LegadoHostSourceRuntime
import org.skepsun.kototoro.legado.host.LegadoHostVariableStore
import org.skepsun.kototoro.legado.host.LegadoSandboxRhino
import org.skepsun.kototoro.legado.host.LegadoScriptTimeout
import org.skepsun.kototoro.legado.host.legadoHostExecutor
import org.skepsun.kototoro.parsers.network.UserAgents
import java.nio.file.Path

// The Legado host itself lives in :source-legado-host, shared with the iOS embedded JVM; the desktop names stay.
internal typealias DesktopLegadoSourceRuntime = LegadoHostSourceRuntime
internal typealias DesktopLegadoSource = LegadoHostSource
internal typealias DesktopLegadoVariableStore = LegadoHostVariableStore
internal typealias DesktopLegadoScriptTimeout = LegadoScriptTimeout
internal val DesktopLegadoRhino: LegadoSandboxRhino get() = LegadoSandboxRhino

/** The desktop's script platform: the desktop agent and Android's own browser-verification texts. */
@Suppress("FunctionName")
internal fun DesktopLegadoScriptPlatform(
    client: OkHttpClient,
    root: Path,
    stores: (String) -> SourcePreferences,
    message: (String) -> Unit = {},
): LegadoHostScriptPlatform = LegadoHostScriptPlatform(
    client = client,
    root = root,
    stores = stores,
    message = message,
    userAgent = { UserAgents.CHROME_DESKTOP },
    platformName = "the desktop",
    browserText = { kind, detail ->
        when (kind) {
            LegadoBrowserMessage.STARTED -> AndroidStrings["legado_browser_verification_started"]
            LegadoBrowserMessage.DONE -> AndroidStrings["legado_browser_verification_done"]
            LegadoBrowserMessage.FAILED -> AndroidStrings["legado_browser_verification_failed"].replace("%s", detail)
                .replace("%1\$s", detail)
        }
    },
)

internal fun desktopLegadoExecutor(
    client: OkHttpClient,
    source: LegadoBookSource,
    variables: LegadoVariableStore?,
): LegadoHttpExecutor = legadoHostExecutor(client, source, variables, { UserAgents.CHROME_DESKTOP }, "the desktop")

/** The desktop's runtime: the category group is titled in the desktop's language. */
@Suppress("FunctionName")
internal fun DesktopLegadoRuntime(
    sources: suspend () -> List<DesktopLegadoSource>,
    createEngine: (DesktopLegadoSource) -> org.skepsun.kototoro.core.javascript.JavaScriptEngine,
    createExecutor: (DesktopLegadoSource) -> LegadoHttpExecutor,
    variableStore: LegadoVariableStore? = null,
): DesktopLegadoSourceRuntime = LegadoHostSourceRuntime(
    sources, createEngine, createExecutor, variableStore, categoryGroupTitle = { desktopText("filters.categoryGroup") },
)
