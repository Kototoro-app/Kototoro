package org.skepsun.kototoro.legado.host

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.core.javascript.RhinoJavaScriptEngine
import org.skepsun.kototoro.core.model.jsonsource.LegadoBookSource
import org.skepsun.kototoro.core.source.SourcePreferenceKind
import org.skepsun.kototoro.core.source.SourcePreferenceUpdateStatus
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import java.nio.file.Path

class LegadoSourcePreferencesTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `variables, login form, loginUrl JS, check and clear share Android store keys`() = runBlocking {
        val stores = MemoryPreferences.stores()
        val sourceStore = stores("legado_source_store")
        val bookStore = stores("legado_book_store")
        val client = OkHttpClient()
        val platform = LegadoHostScriptPlatform(client, directory, stores, platformName = "iOS")
        val variables = LegadoHostVariableStore(platform.store("legado_source_store"))
        val site = "https://example.test"
        val source = LegadoHostSource(
            id = "JSON_LEGADO_TEST",
            config = LegadoBookSource(
                bookSourceName = "Test",
                bookSourceUrl = site,
                variableComment = "填写 1 开启注释",
                loginUrl = """
                    function login() {
                        source.setVariable("from-login");
                        return "已登录:" + source.get("账号");
                    }
                """.trimIndent(),
                loginUi = """[
                    { name: "账号", type: "text" },
                    { name: "密码", type: "password" },
                    { name: "提交登录", type: "button", action: "login()" }
                ]""",
                loginCheckJs = "source.getVariable() || 'none'",
            ),
        )
        val runtime = LegadoHostSourceRuntime(
            sources = { listOf(source) },
            createEngine = { RhinoJavaScriptEngine(platform) },
            createExecutor = { legadoHostExecutor(client, it.config, variables, { "UA" }, "iOS") },
            variableStore = variables,
            sourcePreferences = sourceStore,
            bookPreferences = bookStore,
        )

        val initial = runtime.getPreferences(source.id)
        val vars = initial.nodes.first { it.id == LegadoSourcePreferences.GROUP_VARS }
        assertEquals("填写 1 开启注释", vars.children.first { it.id == LegadoSourcePreferences.NODE_VARIABLE_COMMENT }.summary)
        val login = initial.nodes.first { it.id == LegadoSourcePreferences.GROUP_LOGIN }
        val userField = login.children.first { it.title == "账号" }
        val passField = login.children.first { it.title == "密码" }
        val submitButton = login.children.first { it.title == "提交登录" }
        assertTrue(passField.isSecret)
        assertEquals(SourcePreferenceKind.TEXT, userField.kind)
        assertEquals(SourcePreferenceKind.ACTION, submitButton.kind)

        // Save source variable and book default custom variable.
        val afterVar = runtime.updatePreference(
            source.id, initial.revision, LegadoSourcePreferences.NODE_SOURCE_VARIABLE, SourcePreferenceValue.Text("42"),
        )
        assertEquals(SourcePreferenceUpdateStatus.ACCEPTED, afterVar.status)
        assertEquals("42", variables.getSourceVariable(site))
        assertNotEquals(initial.revision, afterVar.screen.revision)

        // Stale revision is rejected without overwriting.
        val stale = runtime.updatePreference(
            source.id, initial.revision, LegadoSourcePreferences.NODE_SOURCE_VARIABLE, SourcePreferenceValue.Text("99"),
        )
        assertEquals(SourcePreferenceUpdateStatus.REJECTED, stale.status)
        assertEquals("42", variables.getSourceVariable(site))

        val afterBook = runtime.updatePreference(
            source.id, afterVar.screen.revision, LegadoSourcePreferences.NODE_BOOK_DEFAULT_CUSTOM, SourcePreferenceValue.Text("-1"),
        )
        assertEquals(SourcePreferenceUpdateStatus.ACCEPTED, afterBook.status)
        assertEquals(
            SourcePreferenceValue.Text("-1"),
            bookStore.snapshot()[LegadoSourcePreferences.bookDefaultKey(site, "custom")],
        )

        // Save login UI field into Android's `v_<sourceKey>_<name>` key and run loginUi button using loginUrl JS.
        val afterUser = runtime.updatePreference(
            source.id, afterBook.screen.revision, userField.id, SourcePreferenceValue.Text("alice"),
        )
        assertEquals("alice", variables.getVariable(site, "账号"))

        val afterLogin = runtime.updatePreference(
            source.id, afterUser.screen.revision, submitButton.id, SourcePreferenceValue.Action(),
        )
        assertEquals(SourcePreferenceUpdateStatus.ACCEPTED, afterLogin.status)
        assertEquals("已登录:alice", afterLogin.message)
        assertEquals("from-login", variables.getSourceVariable(site))

        // Check login evaluates loginCheckJs.
        val afterCheck = runtime.updatePreference(
            source.id, afterLogin.screen.revision, LegadoSourcePreferences.NODE_LOGIN_CHECK, SourcePreferenceValue.Action(),
        )
        assertEquals("from-login", afterCheck.message)

        // Clear wipes sourceVariable, loginInfo, loginHeader and v_<sourceKey>_* keys.
        variables.putLoginInfo(site, """{"user":"alice"}""")
        variables.putLoginHeader(site, """{"Authorization":"Bearer x"}""")
        val beforeClear = runtime.getPreferences(source.id)
        val afterClear = runtime.updatePreference(
            source.id, beforeClear.revision, LegadoSourcePreferences.NODE_LOGIN_CLEAR, SourcePreferenceValue.Action(),
        )
        assertEquals("已清理", afterClear.message)
        assertNull(variables.getSourceVariable(site))
        assertNull(variables.getVariable(site, "账号"))
        assertNull(variables.getLoginInfo(site))
        assertNull(variables.getLoginHeader(site))
    }

    @Test
    fun `http loginUrl becomes a browser action`() = runBlocking {
        val site = "https://example.test"
        val source = LegadoHostSource(
            id = "JSON_LEGADO_BROWSER",
            config = LegadoBookSource(bookSourceName = "Browser", bookSourceUrl = site, loginUrl = "/account/login"),
        )
        val runtime = LegadoHostSourceRuntime(
            sources = { listOf(source) },
            createEngine = { error("no script needed for plain browser loginUrl") },
            createExecutor = { error("no HTTP needed") },
            sourcePreferences = MemoryPreferences(),
        )
        val screen = runtime.getPreferences(source.id)
        val login = screen.nodes.first { it.id == LegadoSourcePreferences.GROUP_LOGIN }
        val browser = login.children.first { it.id == LegadoSourcePreferences.NODE_LOGIN_BROWSER }
        assertEquals("$site/account/login", browser.actionUrl)
        assertEquals(SourcePreferenceKind.ACTION, browser.kind)
    }
}
