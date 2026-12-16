package com.streamdeck.player.core.designsystem

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Extra bottom space browsing lists leave while the floating mini player is shown, so their last rows can scroll clear of it. */
val LocalMiniPlayerInset = compositionLocalOf { 0.dp }
