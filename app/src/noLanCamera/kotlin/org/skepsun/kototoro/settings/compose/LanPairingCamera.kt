package org.skepsun.kototoro.settings.compose

import android.content.Context
import androidx.compose.runtime.Composable

internal fun supportsLanPairingCamera(context: Context): Boolean = false

@Composable
internal fun LanPairingCamera(onScan: (String) -> Unit, onCancel: () -> Unit) = Unit
