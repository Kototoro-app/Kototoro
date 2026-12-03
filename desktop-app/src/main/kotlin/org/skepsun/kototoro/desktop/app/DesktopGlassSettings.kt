package org.skepsun.kototoro.desktop.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.skepsun.kototoro.core.source.SourcePreferenceEdit
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import org.skepsun.kototoro.core.source.SourcePreferences
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassCustomPreset
import org.skepsun.kototoro.core.ui.glass.GlassScopeConfig
import org.skepsun.kototoro.core.ui.glass.GlassStyle
import org.skepsun.kototoro.core.ui.glass.GlassTuning
import org.skepsun.kototoro.core.ui.glass.GlassTuningParam
import org.skepsun.kototoro.core.ui.glass.GlassTuningScope
import org.skepsun.kototoro.core.ui.glass.GlassTuningState
import org.skepsun.kototoro.core.ui.glass.ParamKind
import org.skepsun.kototoro.core.ui.glass.SharedGlassPreset
import org.skepsun.kototoro.core.ui.glass.SharedLiquidGlassSurface
import org.skepsun.kototoro.core.ui.glass.toCustomPreset
import java.text.DecimalFormat

/**
 * Android's glass finish tuner, persisted for the desktop: every scope config is one JSON text under the same
 * `glass_tuning_<scope>` key Android uses, so the shared [GlassTuningState] resolves values identically on both. An
 * untouched install reads the shared refraction defaults (see [GlassTuning.defaultConfig]).
 */
internal class DesktopGlassSettings(private val preferences: SourcePreferences) {
    data class Model(
        val tuning: GlassTuningState,
        /** Android's `glass_effect_enabled` master switch: off falls back to the flat Material surfaces. */
        val enabled: Boolean,
        val customPresets: List<GlassCustomPreset>,
    )

    private val mutable = MutableStateFlow(read())
    val model: StateFlow<Model> = mutable.asStateFlow()

    private fun text(key: String) = (preferences.snapshot()[key] as? SourcePreferenceValue.Text)?.value

    private fun read(): Model {
        val configs = GlassTuningScope.entries.associateWith { scope ->
            GlassTuning.decode(text(scope.storageKey)).takeIf { it.initialized } ?: GlassTuning.defaultConfig(scope)
        }
        return Model(
            tuning = GlassTuningState(configs),
            enabled = (preferences.snapshot()[ENABLED_KEY] as? SourcePreferenceValue.Toggle)?.value ?: true,
            customPresets = GlassTuning.decodeCustomPresets(text(CUSTOM_KEY)),
        )
    }

    private fun write(changes: Map<String, SourcePreferenceValue?>) {
        preferences.edit(SourcePreferenceEdit(changes = changes))
        mutable.value = read()
    }

    private fun encoded(config: GlassScopeConfig) = SourcePreferenceValue.Text(GlassTuning.encode(config))

    private fun config(scope: GlassTuningScope) = mutable.value.tuning.config(scope)

    fun setValue(scope: GlassTuningScope, param: GlassTuningParam, value: Float) =
        write(mapOf(scope.storageKey to encoded(config(scope).setValue(scope, param, value))))

    fun setFollowGlobal(scope: GlassTuningScope, param: GlassTuningParam, follow: Boolean) =
        write(mapOf(scope.storageKey to encoded(config(scope).setFollowGlobal(scope, param, follow))))

    fun setEnabled(enabled: Boolean) = write(mapOf(ENABLED_KEY to SourcePreferenceValue.Toggle(enabled)))

    /** A preset replaces Global and makes every role follow it, except the roles that carry a delta. */
    fun applyPreset(config: GlassScopeConfig, roleOverrides: Map<GlassTuningScope, Map<String, Float>>) {
        val changes = LinkedHashMap<String, SourcePreferenceValue?>()
        changes[GlassTuningScope.GLOBAL.storageKey] = encoded(config.copy(initialized = true))
        GlassTuningScope.entries.filter { it != GlassTuningScope.GLOBAL }.forEach { role ->
            val overrides = roleOverrides[role]
            changes[role.storageKey] = encoded(
                if (overrides == null) GlassScopeConfig().followAll() else GlassTuning.presetScopeConfig(overrides),
            )
        }
        write(changes)
    }

    fun applyPreset(preset: SharedGlassPreset) = applyPreset(preset.config, preset.roleOverrides)

    fun applyCustom(preset: GlassCustomPreset) = applyPreset(preset.config, preset.scopeOverrides())

    fun restoreDefaults() = write(GlassTuningScope.entries.associate { it.storageKey to encoded(GlassTuning.defaultConfig(it)) })

    fun saveCustomPreset(name: String) {
        val trimmed = name.trim().ifEmpty { return }
        val preset = mutable.value.tuning.toCustomPreset("custom_${System.currentTimeMillis()}", trimmed)
        val others = mutable.value.customPresets.filterNot { it.name == trimmed }
        write(mapOf(CUSTOM_KEY to SourcePreferenceValue.Text(GlassTuning.encodeCustomPresets(others + preset))))
    }

    fun deleteCustomPreset(id: String) = write(mapOf(CUSTOM_KEY to SourcePreferenceValue.Text(
        GlassTuning.encodeCustomPresets(mutable.value.customPresets.filterNot { it.id == id }))))

    private companion object {
        const val ENABLED_KEY = "glass_effect_enabled"
        const val CUSTOM_KEY = "custom_glass_presets"
    }
}

/** Android's glass finish tuner page: live preview, presets, the Global baseline and one section per role. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DesktopGlassSettingsPage(controller: DesktopController, state: DesktopAppState) {
    val settings = controller.glass
    val model by settings.model.collectAsState()
    val active = !state.busy
    var preview by remember { mutableStateOf<Map<Pair<GlassTuningScope, GlassTuningParam>, Float>>(emptyMap()) }
    val previewTuning = remember(model.tuning, preview) { model.tuning.withValues(preview) }
    var savingPreset by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<GlassCustomPreset?>(null) }
    Column(Modifier.widthIn(max = 760.dp).fillMaxWidth().verticalScroll(rememberScrollState())
        .padding(top = LocalDesktopTopInset.current, bottom = 24.dp).testTag("glass-settings")) {
        GlassPreview(previewTuning, model.enabled)
        SwitchLine(AndroidStrings["pref_glass_effect"], AndroidStrings["pref_glass_effect_summary"], model.enabled,
            active, "glass-enabled") { settings.setEnabled(it) }
        if (LocalDesktopInterfaceStyle.current != DesktopInterfaceStyle.IOS) {
            Text(desktopText("glass.iosOnly"), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        HorizontalDivider()
        Text(AndroidStrings["pref_glass_preset"], style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp))
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SharedGlassPreset.entries.forEach { preset ->
                FilterChip(preset.matches(model.tuning), { settings.applyPreset(preset); preview = emptyMap() },
                    { Text(AndroidStrings[preset.stringName]) }, enabled = active,
                    modifier = Modifier.testTag("glass-preset:${preset.id}"))
            }
            model.customPresets.forEach { preset ->
                FilterChip(preset.matches(model.tuning), { settings.applyCustom(preset); preview = emptyMap() },
                    { Text(preset.name) }, enabled = active, modifier = Modifier.testTag("glass-custom:${preset.id}"),
                    trailingIcon = {
                        Text("×", modifier = Modifier.clickable(enabled = active) { deleting = preset }.padding(horizontal = 4.dp))
                    })
            }
        }
        Row(Modifier.padding(horizontal = 8.dp)) {
            TextButton({ savingPreset = true }, enabled = active, modifier = Modifier.testTag("glass-save-preset")) {
                Text(AndroidStrings["pref_glass_save_preset"])
            }
            TextButton({ restoring = true }, enabled = active, modifier = Modifier.testTag("glass-restore")) {
                Text(AndroidStrings["pref_glass_restore_defaults"])
            }
        }
        HorizontalDivider()
        ScopeHeader(AndroidStrings["pref_glass_scope_global"], AndroidStrings["pref_glass_scope_global_desc"])
        GlassTuning.paramsForScope(GlassTuningScope.GLOBAL).forEach { param ->
            ParamControl(param, previewTuning.value(GlassTuningScope.GLOBAL, param), active,
                onPreview = { preview = preview + ((GlassTuningScope.GLOBAL to param) to it) },
                onCommit = {
                    settings.setValue(GlassTuningScope.GLOBAL, param, it)
                    preview = preview - (GlassTuningScope.GLOBAL to param)
                })
        }
        GlassTuningScope.entries.filter { it != GlassTuningScope.GLOBAL }.forEach { scope ->
            RoleScope(scope, previewTuning, active,
                onPreview = { param, value -> preview = preview + ((scope to param) to value) },
                onCommit = { param, value ->
                    settings.setValue(scope, param, value)
                    preview = preview - (scope to param)
                },
                onFollow = { param, follow -> settings.setFollowGlobal(scope, param, follow) })
        }
    }
    if (savingPreset) {
        var name by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { savingPreset = false },
            title = { Text(AndroidStrings["pref_glass_save_preset"]) },
            text = {
                OutlinedTextField(name, { name = it }, singleLine = true,
                    label = { Text(AndroidStrings["pref_glass_custom_preset_name"]) },
                    modifier = Modifier.testTag("glass-preset-name"))
            },
            confirmButton = {
                TextButton({ settings.saveCustomPreset(name); savingPreset = false }, enabled = name.isNotBlank(),
                    modifier = Modifier.testTag("glass-preset-save-ok")) { Text(AndroidStrings["pref_glass_save_preset"]) }
            },
            dismissButton = { TextButton({ savingPreset = false }) { Text(desktopText("common.cancel")) } })
    }
    if (restoring) AlertDialog(onDismissRequest = { restoring = false },
        title = { Text(AndroidStrings["pref_glass_restore_defaults"]) },
        text = { Text(AndroidStrings["pref_glass_restore_defaults_message"]) },
        confirmButton = {
            TextButton({ settings.restoreDefaults(); preview = emptyMap(); restoring = false },
                modifier = Modifier.testTag("glass-restore-ok")) { Text(AndroidStrings["pref_glass_restore_defaults"]) }
        },
        dismissButton = { TextButton({ restoring = false }) { Text(desktopText("common.cancel")) } })
    deleting?.let { target ->
        AlertDialog(onDismissRequest = { deleting = null },
            title = { Text(AndroidStrings["pref_glass_delete_preset"]) },
            text = { Text(AndroidStrings.format("pref_glass_delete_preset_message", target.name)) },
            confirmButton = {
                TextButton({ settings.deleteCustomPreset(target.id); deleting = null }) {
                    Text(AndroidStrings["pref_glass_delete_preset"])
                }
            },
            dismissButton = { TextButton({ deleting = null }) { Text(desktopText("common.cancel")) } })
    }
}

/**
 * The tuning applied to a miniature window: a colourful wall recorded into its own layer, with a top bar, a pill and a
 * bottom panel drawn as glass over it, so every slider's effect is visible without leaving the page.
 */
@Composable
private fun GlassPreview(tuning: GlassTuningState, enabled: Boolean) {
    val backdrop = rememberLayerBackdrop {
        drawRect(Color(0xFF7A7A80))
        drawContent()
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(220.dp)
        .clip(RoundedCornerShape(20.dp)).testTag("glass-preview")) {
        Box(Modifier.fillMaxSize().layerBackdrop(backdrop)
            .background(Brush.linearGradient(listOf(Color(0xFFFF6B8B), Color(0xFFFFB86B), Color(0xFF6BC9FF), Color(0xFF8B6BFF))))) {
            Row(Modifier.fillMaxSize().padding(top = 70.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                repeat(5) { index ->
                    Box(Modifier.size(width = 36.dp, height = 150.dp).background(
                        if (index % 2 == 0) Color.White.copy(alpha = .85f) else Color(0xFF1B1C21).copy(alpha = .8f)))
                }
            }
        }
        val style = GlassStyle(.82f, .24f, 0.dp, 4.dp)
        if (enabled) {
            PreviewGlass(backdrop, tuning, style, GlassComponentRole.TopBar, RoundedCornerShape(20.dp),
                Modifier.align(Alignment.TopCenter).padding(10.dp).fillMaxWidth().height(44.dp), "TopBar")
            PreviewGlass(backdrop, tuning, style, GlassComponentRole.PillControl, RoundedCornerShape(percent = 50),
                Modifier.align(Alignment.CenterStart).padding(start = 16.dp).size(width = 120.dp, height = 40.dp), "Pill")
            PreviewGlass(backdrop, tuning, style, GlassComponentRole.BottomPanel, RoundedCornerShape(24.dp),
                Modifier.align(Alignment.BottomCenter).padding(10.dp).fillMaxWidth(.8f).height(56.dp), "Panel")
        } else {
            Text(AndroidStrings["pref_glass_preview"], color = Color.White, modifier = Modifier.align(Alignment.Center))
        }
    }
}

@Composable
private fun PreviewGlass(backdrop: com.kyant.backdrop.Backdrop, tuning: GlassTuningState, style: GlassStyle,
    role: GlassComponentRole, shape: androidx.compose.ui.graphics.Shape, modifier: Modifier, label: String) {
    SharedLiquidGlassSurface(backdrop, tuning, style, shape, role, modifier = modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.align(Alignment.Center))
    }
}

@Composable
private fun ScopeHeader(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SwitchLine(title: String, summary: String?, checked: Boolean, enabled: Boolean, tag: String,
    onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }
        .padding(horizontal = 16.dp, vertical = 8.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            summary?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked, null, enabled = enabled)
    }
}

@Composable
private fun RoleScope(scope: GlassTuningScope, tuning: GlassTuningState, enabled: Boolean,
    onPreview: (GlassTuningParam, Float) -> Unit, onCommit: (GlassTuningParam, Float) -> Unit,
    onFollow: (GlassTuningParam, Boolean) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val overrides = GlassTuning.paramsForScope(scope).count { !tuning.isFollowingGlobal(scope, it) }
    val description = AndroidStrings["pref_glass_scope_${scope.prefKey}_desc"].let {
        if (overrides > 0) it + " · " + AndroidStrings.format("pref_glass_local_overrides_count", overrides) else it
    }
    Column(Modifier.fillMaxWidth()) {
        ScopeHeader(AndroidStrings["pref_glass_scope_${scope.prefKey}"], description,
            Modifier.clickable { expanded = !expanded }.testTag("glass-scope:${scope.prefKey}"))
        AnimatedVisibility(expanded) {
            Column {
                GlassTuning.paramsForScope(scope).forEach { param ->
                    val follow = tuning.isFollowingGlobal(scope, param)
                    Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { onFollow(param, !follow) }
                        .padding(start = 16.dp, end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(paramTitle(param), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(AndroidStrings["pref_glass_follow_global"], style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Switch(follow, null, enabled = enabled, modifier = Modifier.padding(start = 8.dp)
                            .testTag("glass-follow:${scope.prefKey}:${param.key}"))
                    }
                    if (follow) {
                        Text(AndroidStrings.format("pref_glass_follow_global_summary_value",
                            formatValue(param, tuning.value(scope, param))),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp))
                    } else ParamControl(param, tuning.value(scope, param), enabled,
                        onPreview = { onPreview(param, it) }, onCommit = { onCommit(param, it) })
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .4f))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ParamControl(param: GlassTuningParam, value: Float, enabled: Boolean,
    onPreview: (Float) -> Unit, onCommit: (Float) -> Unit) {
    when (param.kind) {
        ParamKind.SWITCH -> SwitchLine(paramTitle(param), null, value >= .5f, enabled, "glass-param:${param.key}") {
            onCommit(if (it) param.max else 0f)
        }
        ParamKind.OPTION -> Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Text(paramTitle(param), style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0 to "default", 1 to "ambient", 2 to "plain").forEach { (option, name) ->
                    FilterChip(value.toInt() == option, { onCommit(option.toFloat()) },
                        { Text(AndroidStrings["pref_glass_highlight_style_$name"]) }, enabled = enabled,
                        modifier = Modifier.testTag("glass-param:${param.key}:$option"))
                }
            }
        }
        ParamKind.SLIDER -> {
            var pending by remember(value) { mutableStateOf(value) }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(paramTitle(param), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(formatValue(param, pending), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Slider(pending.coerceIn(param.min, param.max), { pending = it; onPreview(it) },
                    modifier = Modifier.testTag("glass-param:${param.key}"), enabled = enabled,
                    onValueChangeFinished = { onCommit(pending) }, valueRange = param.min..param.max,
                    steps = ((param.max - param.min) / param.step).toInt() - 1)
            }
        }
    }
}

private fun paramTitle(param: GlassTuningParam): String = AndroidStrings[when (param) {
    GlassTuningParam.GLASS_ENABLED -> "pref_glass_param_glass_enabled"
    GlassTuningParam.VIBRANCY -> "pref_glass_param_vibrancy"
    GlassTuningParam.SATURATION -> "pref_glass_param_saturation"
    GlassTuningParam.BRIGHTNESS -> "pref_glass_param_brightness"
    GlassTuningParam.BLUR_RADIUS_DP -> "pref_glass_param_blur_radius"
    GlassTuningParam.LENS_HEIGHT_DP -> "pref_glass_param_lens_height"
    GlassTuningParam.LENS_AMOUNT_DP -> "pref_glass_param_lens_amount"
    GlassTuningParam.DEPTH_EFFECT -> "pref_glass_param_depth_effect"
    GlassTuningParam.CHROMATIC_ABERRATION -> "pref_glass_param_chromatic_aberration"
    GlassTuningParam.SURFACE_ALPHA -> "pref_glass_param_surface_alpha"
    GlassTuningParam.RIM_ENABLED -> "pref_glass_param_rim"
    GlassTuningParam.RIM_ALPHA -> "pref_glass_param_rim_alpha"
    GlassTuningParam.HIGHLIGHT_STYLE -> "pref_glass_param_highlight_style"
    GlassTuningParam.HAIRLINE_ENABLED -> "pref_glass_param_hairline"
    GlassTuningParam.HAIRLINE_ALPHA -> "pref_glass_param_hairline_alpha"
    GlassTuningParam.SHADOW_ENABLED -> "pref_glass_param_shadow"
    GlassTuningParam.SHADOW_RADIUS_DP -> "pref_glass_param_shadow_radius"
    GlassTuningParam.SHADOW_OFFSET_DP -> "pref_glass_param_shadow_offset"
    GlassTuningParam.SHADOW_ALPHA -> "pref_glass_param_shadow_alpha"
    GlassTuningParam.PRESS_HIGHLIGHT_ALPHA -> "pref_glass_param_press_highlight"
    GlassTuningParam.PRESS_INNER_SHADOW_RADIUS_DP -> "pref_glass_param_press_inner_radius"
    GlassTuningParam.PRESS_INNER_SHADOW_ALPHA -> "pref_glass_param_press_inner_alpha"
    GlassTuningParam.PRESS_CHROMATIC_ABERRATION -> "pref_glass_param_press_chromatic"
    GlassTuningParam.PRESS_SCALE_PERCENT -> "pref_glass_param_press_scale"
    GlassTuningParam.PRESS_LENS_STRENGTH -> "pref_glass_param_press_lens"
}]

private fun formatValue(param: GlassTuningParam, value: Float): String = when (param) {
    GlassTuningParam.BLUR_RADIUS_DP, GlassTuningParam.LENS_HEIGHT_DP, GlassTuningParam.LENS_AMOUNT_DP,
    GlassTuningParam.SHADOW_RADIUS_DP, GlassTuningParam.SHADOW_OFFSET_DP,
    GlassTuningParam.PRESS_INNER_SHADOW_RADIUS_DP -> "${value.toInt()} dp"
    GlassTuningParam.PRESS_SCALE_PERCENT -> "${value.toInt()}%"
    GlassTuningParam.SATURATION -> "${DecimalFormat("0.00").format(value)}×"
    GlassTuningParam.BRIGHTNESS -> (if (value > 0f) "+" else "") + DecimalFormat("0.00").format(value)
    else -> DecimalFormat("0.00").format(value)
}
