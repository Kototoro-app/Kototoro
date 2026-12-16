package org.skepsun.kototoro.reader.novel.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.reader.novel.ambience.AmbienceScene
import org.skepsun.kototoro.reader.novel.ambience.AmbienceStatus
import org.skepsun.kototoro.reader.novel.ambience.AmbienceTrack
import org.skepsun.kototoro.reader.novel.ambience.NovelAmbienceSession
import org.skepsun.kototoro.reader.ui.compose.design.ReaderOptionDivider
import org.skepsun.kototoro.reader.ui.compose.design.ReaderOptionSwitchRow
import org.skepsun.kototoro.reader.ui.compose.design.ReaderSliderRow
import org.skepsun.kototoro.reader.ui.compose.design.currentReaderPanelColors
import kotlin.math.roundToInt

@Composable
internal fun NovelAmbiencePanel(
    session: NovelAmbienceSession,
    onBack: () -> Unit,
    onClose: () -> Unit,
    dragModifier: Modifier,
    eInk: Boolean,
) {
    val state by session.state.collectAsStateWithLifecycle()
    val colors = currentReaderPanelColors()
    var expanded by remember { mutableStateOf(false) }
    val saved = state.saved
    val mix = state.mix
    val playing = state.status == AmbienceStatus.PLAYING
    Column(Modifier.fillMaxSize().testTag("novel-ambience")) {
        Row(
            modifier = Modifier.fillMaxWidth().then(dragModifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_browser_arrow_back), stringResource(R.string.back))
            }
            Text(stringResource(R.string.novel_ambience), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, stringResource(R.string.close))
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            if (state.speechActive) {
                Text(
                    stringResource(R.string.novel_ambience_speech),
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (saved != null && mix == null) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        .background(colors.selectedContainer, MaterialTheme.shapes.medium)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.novel_ambience_last, stringResource(saved.scene.title)),
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = session::resume, enabled = !state.speechActive) {
                        Text(stringResource(R.string.novel_ambience_resume))
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AmbienceScene.entries.forEach { scene ->
                    val selected = scene == mix?.scene
                    val shape = RoundedCornerShape(14.dp)
                    Column(
                        Modifier.weight(1f)
                            .clip(shape)
                            .background(if (selected) colors.selectedContainer else colors.card)
                            .border(1.dp, if (selected) colors.accent else colors.divider, shape)
                            .tvFocusable(shape = shape, addFocusTarget = false)
                            .selectable(
                                selected = selected,
                                enabled = !state.speechActive,
                                role = Role.RadioButton,
                                onClick = { session.choose(scene) },
                            )
                            .padding(6.dp),
                    ) {
                        SceneArt(scene, eInk)
                        Text(
                            stringResource(scene.title),
                            Modifier.padding(top = 4.dp),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(
                            stringResource(scene.subtitle),
                            color = colors.contentSecondary,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 52.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val status = when (state.status) {
                    AmbienceStatus.PAUSED -> R.string.novel_ambience_paused
                    AmbienceStatus.STOPPED -> R.string.novel_ambience_stopped
                    AmbienceStatus.PLAYING -> if (state.volume == 0 || mix?.levels?.all { it == 0 } == true) {
                        R.string.novel_ambience_muted
                    } else {
                        R.string.novel_ambience_playing
                    }
                    AmbienceStatus.FAILED -> R.string.novel_ambience_error
                }
                Text(
                    stringResource(status),
                    Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (mix != null) {
                    TextButton(
                        onClick = { if (playing) session.stop() else session.resume() },
                        enabled = !state.speechActive,
                    ) {
                        Text(stringResource(if (playing) R.string.novel_ambience_stop else R.string.novel_ambience_resume))
                    }
                }
            }
            ReaderOptionDivider()
            LevelSlider(stringResource(R.string.novel_ambience_volume), state.volume, session::setVolume)
            if (state.canRemember) {
                ReaderOptionSwitchRow(
                    stringResource(R.string.novel_ambience_remember),
                    checked = saved != null,
                    onCheckedChange = session::remember,
                    enabled = state.mixReady || saved != null,
                    subtitle = stringResource(R.string.novel_ambience_memory_note),
                )
            }
            if (mix != null) {
                ReaderOptionDivider()
                TextButton(onClick = { expanded = !expanded }, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text(stringResource(if (expanded) R.string.novel_ambience_fold else R.string.novel_ambience_custom))
                }
                if (expanded) {
                    AmbienceTrack.entries.forEach { track ->
                        LevelSlider(stringResource(track.title), mix.levels[track.ordinal]) {
                            session.setLevel(track, it)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LevelSlider(label: String, level: Int, onChange: (Int) -> Unit) {
    ReaderSliderRow(
        label = label,
        valueLabel = "$level%",
        value = level.toFloat(),
        valueRange = 0f..100f,
        onValueChange = { onChange(it.roundToInt()) },
        contentPadding = PaddingValues(horizontal = 16.dp),
    )
}

private val AmbienceTrack.title: Int
    get() = when (this) {
        AmbienceTrack.RAIN -> R.string.novel_ambience_rain
        AmbienceTrack.THUNDER -> R.string.novel_ambience_thunder
        AmbienceTrack.FIRE -> R.string.novel_ambience_fire
        AmbienceTrack.WAVES -> R.string.novel_ambience_waves
    }

private val AmbienceScene.title: Int
    get() = when (this) {
        AmbienceScene.RAIN -> R.string.novel_ambience_rainy_night
        AmbienceScene.FIREPLACE -> R.string.novel_ambience_fireplace
        AmbienceScene.SEASIDE -> R.string.novel_ambience_seaside
    }

private val AmbienceScene.subtitle: Int
    get() = when (this) {
        AmbienceScene.RAIN -> R.string.novel_ambience_rain_mix
        AmbienceScene.FIREPLACE -> R.string.novel_ambience_fire_mix
        AmbienceScene.SEASIDE -> R.string.novel_ambience_waves
    }

/** Small vector thumbnails; e-ink follows the panel instead of using colored fills. */
@Composable
private fun SceneArt(scene: AmbienceScene, eInk: Boolean) {
    val palette = currentReaderPanelColors()
    val background = if (eInk) palette.container else when (scene) {
        AmbienceScene.RAIN -> Color(0xFF244357)
        AmbienceScene.FIREPLACE -> Color(0xFF633B43)
        AmbienceScene.SEASIDE -> Color(0xFF325D61)
    }
    val ink = if (eInk) palette.content else when (scene) {
        AmbienceScene.RAIN -> Color(0xFF91B6CC)
        AmbienceScene.FIREPLACE -> Color(0xFFFFB37E)
        AmbienceScene.SEASIDE -> Color(0xFFA9D7CC)
    }
    Canvas(Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(9.dp)).background(background)) {
        val w = size.width
        val h = size.height
        when (scene) {
            AmbienceScene.RAIN -> repeat(9) { index ->
                val x = index * w / 8
                drawLine(ink, Offset(x + w * .08f, h * .16f), Offset(x, h * .84f), 1.dp.toPx())
            }
            AmbienceScene.FIREPLACE -> repeat(4) { index ->
                val width = w * (.16f + index * .12f)
                drawOval(ink, Offset(center.x - width / 2, h * (.2f + index * .16f)), Size(width, h * .14f))
            }
            AmbienceScene.SEASIDE -> repeat(4) { index ->
                drawArc(
                    color = ink,
                    startAngle = 10f,
                    sweepAngle = 160f,
                    useCenter = false,
                    topLeft = Offset(.1f * w, h * (.12f * index - .05f)),
                    size = Size(w * .8f, h * .5f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()),
                )
            }
        }
    }
}
