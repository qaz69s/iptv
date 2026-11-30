package com.streamdeck.player.feature.cast

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import com.streamdeck.player.core.designsystem.R as DR

@HiltViewModel
class CastViewModel @Inject constructor(val cast: CastController) : ViewModel()

/**
 * Cast icon plus remote controls while connected (pause / volume / stop). Renders nothing when Google Play
 * services are missing (e.g. many TV boxes), so callers can always place it.
 */
@Composable
fun CastButton(vm: CastViewModel = hiltViewModel()) {
    LaunchedEffect(Unit) { vm.cast.ensureInitialized() }
    if (!vm.cast.isAvailable) return
    val state by vm.cast.state.collectAsStateWithLifecycle()
    Row(verticalAlignment = Alignment.CenterVertically) {
        (state as? CastState.Connected)?.let { c ->
            IconButton(onClick = vm.cast::togglePause) {
                Icon(if (c.playing) Icons.Default.Pause else Icons.Default.PlayArrow, stringResource(R.string.cast_toggle), tint = Color.White)
            }
            IconButton(onClick = { vm.cast.adjustVolume(-VOLUME_STEP) }) { Icon(Icons.AutoMirrored.Filled.VolumeDown, stringResource(R.string.cast_volume_down), tint = Color.White) }
            IconButton(onClick = { vm.cast.adjustVolume(VOLUME_STEP) }) { Icon(Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.cast_volume_up), tint = Color.White) }
            IconButton(onClick = vm.cast::stop) { Icon(Icons.Default.Stop, stringResource(R.string.cast_stop), tint = Color.White) }
        }
        // Our own picker instead of MediaRouteButton: its dialog needs an AppCompat activity theme and crashed the app.
        // The picker is drawn by CastDialogs, because this button disappears when the player controls auto-hide.
        IconButton(onClick = vm.cast::openPicker) {
            Icon(
                if (state is CastState.Connected) Icons.Default.CastConnected else Icons.Default.Cast,
                stringResource(R.string.cast), tint = Color.White,
            )
        }
    }
}

/**
 * Cast device picker and the "not castable" notice. Place it next to the player (not inside the auto-hiding
 * controls) so the dialogs stay open while the controls fade out.
 */
@Composable
fun CastDialogs(vm: CastViewModel = hiltViewModel()) {
    if (!vm.cast.isAvailable) return
    val state by vm.cast.state.collectAsStateWithLifecycle()
    val picking by vm.cast.pickerOpen.collectAsStateWithLifecycle()
    DisposableEffect(Unit) { onDispose { vm.cast.closePicker() } }
    if (picking) {
        val connected = state as? CastState.Connected
        val selector = vm.cast.routeSelector
        when {
            connected != null -> AlertDialog(
                onDismissRequest = vm.cast::closePicker,
                title = { Text(connected.deviceName) },
                confirmButton = { TextButton(onClick = { vm.cast.stop(); vm.cast.closePicker() }) { Text(stringResource(R.string.cast_stop)) } },
                dismissButton = { TextButton(onClick = vm.cast::closePicker) { Text(stringResource(DR.string.ds_cancel)) } },
            )
            selector != null -> RoutePicker(selector, vm.cast::closePicker)
        }
    }
    if (state == CastState.NotCastable) {
        AlertDialog(
            onDismissRequest = vm.cast::dismissNotCastable,
            text = { Text(stringResource(R.string.cast_not_castable)) },
            confirmButton = { TextButton(onClick = vm.cast::dismissNotCastable) { Text(stringResource(DR.string.ds_ok)) } },
        )
    }
}

private const val VOLUME_STEP = 0.05

/** Lists Cast receivers on the network (scanning while open); picking one lets the Cast framework start the session. */
@Composable
private fun RoutePicker(selector: MediaRouteSelector, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val router = remember { MediaRouter.getInstance(ctx.applicationContext) }
    var routes by remember { mutableStateOf(emptyList<MediaRouter.RouteInfo>()) }
    DisposableEffect(selector) {
        fun refresh() {
            routes = router.routes.filter { !it.isDefaultOrBluetooth && it.isEnabled && it.matchesSelector(selector) }
        }
        val callback = object : MediaRouter.Callback() {
            override fun onRouteAdded(r: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
            override fun onRouteRemoved(r: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
            override fun onRouteChanged(r: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
        }
        router.addCallback(selector, callback, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
        refresh()
        onDispose { router.removeCallback(callback) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.cast_choose_device)) },
        text = {
            if (routes.isEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.cast_searching), Modifier.padding(start = 12.dp))
                }
            } else {
                Column {
                    routes.forEach { route ->
                        TextButton(onClick = { router.selectRoute(route); onDismiss() }, modifier = Modifier.fillMaxWidth()) {
                            Text(route.name, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(DR.string.ds_cancel)) } },
    )
}
