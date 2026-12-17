package com.streamdeck.player.core.designsystem

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.text.format.DateFormat
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.decode.DataSource
import coil.request.ImageRequest
import com.streamdeck.player.core.datastore.LogoShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Date
import kotlin.math.abs

// ---------------------------------------------------------------- focus surface

/**
 * Clickable surface shared by phone and TV. On TV the focused state is very visible (spec §8.6):
 * accent border, optional light fill ([focusFill]) and a small scale-up. [content] receives the focus state so
 * text can switch to the dark-on-light colours of the design.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FocusSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(14.dp),
    container: Color = SdTheme.palette.card,
    focusFill: Boolean = false,
    focusScale: Float = 1f,
    border: Color? = null,
    onLongClick: (() -> Unit)? = null,
    contentDescription: String? = null,
    enabled: Boolean = true,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val p = SdTheme.palette
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val bg = if (focused && focusFill) p.focusFill else container
    val ring = when {
        focused -> p.accent
        border != null -> border
        else -> Color.Transparent
    }
    // Focus grows and a press dips, both on springs read in the draw phase only: moving focus along a TV row or
    // tapping a row never re-lays out the list, and a quick D-pad run retargets smoothly instead of snapping.
    val focusGrowth by animateFloatAsState(if (focused) focusScale else 1f, SdMotion.spatialSnappy(), label = "surfaceFocus")
    val press by animateFloatAsState(if (pressed && enabled) 1f else 0f, SdMotion.spatialSnappy(), label = "surfacePress")
    val animatedBg by animateColorAsState(bg, SdMotion.effects(), label = "surfaceBg")
    val animatedRing by animateColorAsState(ring, SdMotion.effects(), label = "surfaceRing")
    val ringWidth = if (focused) 2.5.dp else 1.dp
    Box(
        modifier
            .graphicsLayer {
                // The dip is a fixed few pixels, so a small icon button and a full-width list row both read the same.
                val dip = if (size.width > 0f) (PRESS_DEPTH_DP.dp.toPx() * 2f / size.width).coerceAtMost(MAX_PRESS_DIP) else 0f
                val s = focusGrowth * (1f - dip * press)
                scaleX = s
                scaleY = s
            }
            .onFocusChanged { focused = it.isFocused || it.hasFocus }
            .clip(shape)
            .then(if (bg != Color.Transparent || animatedBg.alpha > 0f) Modifier.background(animatedBg, shape) else Modifier)
            .then(if (ring != Color.Transparent || animatedRing.alpha > 0f) Modifier.border(ringWidth, animatedRing, shape) else Modifier)
            .combinedClickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .then(if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier),
    ) {
        CompositionLocalProvider(LocalContentColor provides if (focused && focusFill) p.onFocusFill else p.textPrimary) {
            content(focused)
        }
    }
}

/** A pressed surface sinks in by this much on each side (touch and the TV OK key): the tap landed. */
private const val PRESS_DEPTH_DP = 3f
private const val MAX_PRESS_DIP = 0.06f

/** Runs [block] when this element (or a child) gains focus — used by TV heroes that follow the focused card. */
fun Modifier.onFocusGained(block: () -> Unit): Modifier = this.onFocusChanged { if (it.hasFocus) block() }

// ---------------------------------------------------------------- chips, badges, progress

/** Pill chip with an optional count: `全部 763`. Selected = accent fill. */
@Composable
fun SdChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    count: Int? = null,
    leading: ImageVector? = null,
    compact: Boolean = false,
) {
    val p = SdTheme.palette
    FocusSurface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(50),
        container = if (selected) p.accent else p.card,
        border = if (selected) null else p.stroke,
        focusFill = !selected,
        contentDescription = listOfNotNull(label, count?.toString()).joinToString(" "),
    ) { focused ->
        val fg = when {
            selected -> p.onAccent
            focused -> p.onFocusFill
            else -> p.textPrimary
        }
        Row(
            Modifier.padding(horizontal = if (compact) 12.dp else 14.dp, vertical = if (compact) 6.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (leading != null) Icon(leading, null, tint = fg, modifier = Modifier.size(16.dp))
            Text(label, color = fg, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (count != null) Text(count.toString(), color = fg.copy(alpha = 0.7f), style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

/** Red “LIVE” tag. */
@Composable
fun LiveBadge(modifier: Modifier = Modifier, small: Boolean = false) {
    Text(
        stringResource(R.string.ds_live),
        color = SdTheme.palette.onLive,
        fontWeight = FontWeight.Bold,
        fontSize = if (small) 10.sp else 12.sp,
        letterSpacing = 1.sp,
        modifier = modifier.background(SdTheme.palette.live, RoundedCornerShape(6.dp)).padding(horizontal = if (small) 5.dp else 8.dp, vertical = 2.dp),
    )
}

/** Outlined accent tag, e.g. “回看”. */
@Composable
fun OutlineTag(text: String, modifier: Modifier = Modifier, color: Color = SdTheme.palette.accent) {
    Text(
        text, color = color, style = MaterialTheme.typography.labelMedium,
        modifier = modifier.border(1.dp, color, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** Thin rounded progress bar used for programme progress everywhere. */
@Composable
fun SdProgress(progress: Float, modifier: Modifier = Modifier, height: Dp = 3.dp, color: Color = SdTheme.palette.accent) {
    val p = SdTheme.palette
    Box(
        modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(50)).background(p.track)
            .drawBehind {
                val w = size.width * progress.coerceIn(0f, 1f)
                drawRoundRect(color, size = size.copy(width = w), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
            },
    )
}

// ---------------------------------------------------------------- logo

/** Calm, muted placeholder tones (shown before / without a logo); white initials stay readable on all of them. */
private val LOGO_COLORS = listOf(
    Color(0xFF3A4A6B), Color(0xFF5B4A6E), Color(0xFF2F5D5A), Color(0xFF6B4F3F),
    Color(0xFF4A5568), Color(0xFF3F5B78), Color(0xFF6A4552), Color(0xFF4B5E46),
)

/** Deterministic, muted placeholder colour per channel name. */
fun logoColor(name: String): Color = LOGO_COLORS[abs(name.hashCode()) % LOGO_COLORS.size]

/** Width : height of the rounded logo tile (16:10), so wide wordmarks fill it instead of shrinking into a square. */
const val LOGO_TILE_ASPECT = 1.6f

/** Corner radius of the rounded logo tile as a share of its height (same look at every size). */
private const val LOGO_CORNER_RATIO = 0.2f

/** Even padding around the logo artwork as a share of the tile height (circle plates need more). */
private const val LOGO_INSET_RATIO = 0.1f
private const val LOGO_CIRCLE_INSET_RATIO = 0.17f

/** Standard logo heights, so lists, side panel, player header and guide look the same. */
object LogoSize {
    /** Rows of channel lists, the side panel and the portrait player's channel list. */
    val ListRow = 40.dp

    /** Header next to the channel name (portrait player, TV hero). */
    val Header = 44.dp

    /** Tight rows (EPG grid channel column on phones). */
    val Compact = 28.dp

    /** Artwork area of grid tiles and cards. */
    val Tile = 50.dp

    /** Large detail panels (guide preview, programme page). */
    val Hero = 72.dp
}

/** Tile width for a logo of height [height] under the current shape: 16:10 when rounded, 1:1 for square / circle. */
@Composable
fun logoTileWidth(height: Dp): Dp = if (LocalLogoShape.current == LogoShape.ROUNDED) height * LOGO_TILE_ASPECT else height

/**
 * Channel logo tile, [size] tall. The shape follows [LocalLogoShape] (settings): rounded = 16:10 tile, square = 1:1
 * with small corners, circle. The artwork fills the tile with a small even inset (ContentScale.Fit), on a neutral
 * plate with a hairline border; only white / light logos get a solid brand-colour plate (see [computeLogoPlate],
 * cached per URL). Without a logo, while it loads or when it fails, a gradient seeded from the channel name shows
 * the initials; the real logo crossfades in once its plate is known. Requests are down-sampled to the displayed
 * size (spec §5); SVG logos are rasterised by the app's ImageLoader at that size.
 */
@Composable
fun ChannelLogo(url: String?, name: String, size: Dp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val key = url?.takeIf { it.isNotBlank() }
    var loaded by remember(key) { mutableStateOf(false) }
    var plate by remember(key) { mutableStateOf(key?.let { LogoPlateCache.get(it) }) }
    var decoded by remember(key) { mutableStateOf<Bitmap?>(null) }
    // Logos served from the memory cache (scrolling back) appear at once instead of fading in again.
    var instant by remember(key) { mutableStateOf(false) }
    val logoShape = LocalLogoShape.current
    val width = logoTileWidth(size)
    val shape = logoTileShape(logoShape, size)
    val inset = size * if (logoShape == LogoShape.CIRCLE) LOGO_CIRCLE_INSET_RATIO else LOGO_INSET_RATIO
    val revealed = loaded && plate != null
    val reveal by animateFloatAsState(if (revealed) 1f else 0f, animationSpec = if (instant) snap() else tween(280), label = "logoReveal")
    val colors = logoPlateColors(plate)
    val bg by animateColorAsState(colors.first, animationSpec = tween(220), label = "logoPlate")
    val ring by animateColorAsState(colors.second, animationSpec = tween(220), label = "logoRing")

    LaunchedEffect(decoded) {
        val bmp = decoded ?: return@LaunchedEffect
        if (key == null || plate != null) return@LaunchedEffect
        val c = withContext(Dispatchers.Default) { runCatching { computeLogoPlate(bmp) }.getOrNull() } ?: LogoPlate.Neutral
        LogoPlateCache.put(key, c)
        plate = c
    }

    Box(
        modifier.size(width, size).clip(shape).semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        if (reveal < 1f) LogoPlaceholder(name, width, size, Modifier.matchParentSize().graphicsLayer { alpha = 1f - reveal })
        if (reveal > 0f) {
            Box(Modifier.matchParentSize().graphicsLayer { alpha = reveal }.background(bg, shape).border(LOGO_HAIRLINE, ring, shape))
        }
        if (key != null) {
            val request = remember(key, width, size) {
                with(density) {
                    // Software bitmap so the plate can be computed from the pixels.
                    ImageRequest.Builder(ctx).data(key).size(width.roundToPx(), size.roundToPx()).allowHardware(false).crossfade(false).build()
                }
            }
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                onState = { s ->
                    loaded = s is AsyncImagePainter.State.Success
                    if (s is AsyncImagePainter.State.Success) instant = s.result.dataSource == DataSource.MEMORY_CACHE && plate != null
                    if (s is AsyncImagePainter.State.Success && plate == null) {
                        val bmp = (s.result.drawable as? BitmapDrawable)?.bitmap
                        if (bmp != null) decoded = bmp else plate = LogoPlate.Neutral
                    }
                },
                modifier = Modifier.matchParentSize().padding(inset).graphicsLayer { alpha = reveal },
            )
        }
    }
}

private val LOGO_HAIRLINE = 0.75.dp

private fun logoTileShape(logoShape: LogoShape, height: Dp): Shape = when (logoShape) {
    LogoShape.CIRCLE -> CircleShape
    LogoShape.SQUARE -> RoundedCornerShape(height * 0.1f)
    LogoShape.ROUNDED -> RoundedCornerShape(height * LOGO_CORNER_RATIO)
}

/** Plate fill and hairline colour for the current theme; null (not computed yet) reads as neutral. */
@Composable
private fun logoPlateColors(plate: LogoPlate?): Pair<Color, Color> {
    val p = SdTheme.palette
    val neutral = if (p.isDark) p.cardHigh else LOGO_PLATE_LIGHT
    val neutralRing = if (p.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.08f)
    return when (plate) {
        null, LogoPlate.Neutral -> neutral to neutralRing
        LogoPlate.Light -> LOGO_PLATE_LIGHT to Color.Black.copy(alpha = 0.08f)
        is LogoPlate.Solid -> plate.color to Color.Black.copy(alpha = 0.06f)
    }
}

/** No-logo plate: name-seeded gradient with bold white initials sized to fit. */
@Composable
private fun LogoPlaceholder(name: String, width: Dp, height: Dp, modifier: Modifier) {
    val colors = remember(name) { logoPlaceholderGradient(name) }
    val label = remember(name) { logoInitials(name) }
    val fontSize = with(androidx.compose.ui.platform.LocalDensity.current) {
        logoInitialsSize(label, width.value, height.value).dp.toSp()
    }
    Box(
        modifier.background(Brush.linearGradient(listOf(colors.first, colors.second))),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            fontSize = fontSize,
            lineHeight = fontSize,
            style = TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.25f), Offset(0f, 1f), 3f)),
        )
    }
}

// ---------------------------------------------------------------- headers, search, key hints

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    count: Int? = null,
    action: String? = null,
    onAction: (() -> Unit)? = null,
    actionIcon: ImageVector? = null,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = SdTheme.palette.textPrimary)
        if (count != null) {
            Text(count.toString(), style = MaterialTheme.typography.bodyMedium, color = SdTheme.palette.textTertiary, modifier = Modifier.padding(start = 8.dp))
        }
        Box(Modifier.weight(1f))
        if (action != null && onAction != null) {
            FocusSurface(onClick = onAction, shape = RoundedCornerShape(8.dp), container = Color.Transparent, contentDescription = action) {
                Row(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(action, color = SdTheme.palette.accent, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    if (actionIcon != null) Icon(actionIcon, null, tint = SdTheme.palette.accent, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

/** Rounded search box of the phone home (search-as-you-type; the ViewModel debounces). */
@Composable
fun SdSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val p = SdTheme.palette
    Row(
        modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(14.dp)).background(p.card).border(1.dp, p.stroke, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Search, null, tint = p.textSecondary, modifier = Modifier.size(22.dp))
        Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            if (value.isEmpty()) Text(placeholder, color = p.textTertiary, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = p.textPrimary),
                cursorBrush = SolidColor(p.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = placeholder },
            )
        }
        if (value.isNotEmpty()) {
            FocusSurface(onClick = { onValueChange("") }, shape = CircleShape, container = Color.Transparent, contentDescription = stringResource(R.string.ds_clear)) {
                Icon(Icons.Default.Close, null, tint = p.textSecondary, modifier = Modifier.padding(4.dp).size(18.dp))
            }
        }
    }
}

/** “[OK] 观看” remote hint of the TV screens. */
@Composable
fun KeyHint(key: String, label: String, modifier: Modifier = Modifier) {
    val p = SdTheme.palette
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            key, color = p.textPrimary, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
            modifier = Modifier.background(p.cardHigh, RoundedCornerShape(5.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
        )
        Text(label, color = p.textSecondary, style = MaterialTheme.typography.labelMedium)
    }
}

// ---------------------------------------------------------------- settings rows (我的)

/** Rounded group of settings rows with a small grey caption above it. */
@Composable
fun SettingsGroup(title: String?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth()) {
        if (title != null) {
            Text(title, color = SdTheme.palette.textTertiary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 18.dp, top = 20.dp, bottom = 10.dp))
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(SdTheme.palette.card)) { content() }
    }
}

/**
 * Shape of an icon plate [size] wide, following the icon style setting ([LocalLogoShape]): circle, square (small
 * corners) or rounded square, so settings icons, badges and channel logos share one style.
 */
@Composable
fun iconPlateShape(size: Dp): Shape = when (LocalLogoShape.current) {
    LogoShape.CIRCLE -> CircleShape
    LogoShape.SQUARE -> RoundedCornerShape(size * 0.1f)
    LogoShape.ROUNDED -> RoundedCornerShape(size * 0.3f)
}

/** Coloured icon tile used by settings rows; its shape follows the icon style setting. */
@Composable
fun IconTile(icon: ImageVector, tint: Color, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    Box(modifier.size(size).clip(iconPlateShape(size)).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(size * 0.55f))
    }
}

/**
 * One settings row: icon tile, title (+ optional hint), value text and chevron, or a [trailing] slot (switch).
 * [divider] draws the hairline between rows of a group.
 */
@Composable
fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tint: Color = SdTheme.palette.accent,
    value: String? = null,
    hint: String? = null,
    divider: Boolean = true,
    enabled: Boolean = true,
    chevron: Boolean = true,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val p = SdTheme.palette
    FocusSurface(
        onClick = { onClick?.invoke() },
        enabled = enabled && onClick != null,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(0.dp),
        container = Color.Transparent,
        focusFill = false,
        contentDescription = listOfNotNull(title, value).joinToString(", "),
    ) {
        Column {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    IconTile(icon, tint)
                    Box(Modifier.size(14.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(title, color = if (enabled) p.textPrimary else p.textTertiary, style = MaterialTheme.typography.bodyLarge)
                    if (hint != null) Text(hint, color = p.textTertiary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (value != null) Text(value, color = p.textSecondary, style = MaterialTheme.typography.bodyMedium, maxLines = 1, modifier = Modifier.padding(start = 8.dp))
                if (trailing != null) {
                    trailing()
                } else if (chevron && onClick != null) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = p.textTertiary, modifier = Modifier.padding(start = 6.dp).size(20.dp))
                }
            }
            if (divider) Box(Modifier.fillMaxWidth().padding(start = if (icon != null) 70.dp else 16.dp).height(0.5.dp).background(p.stroke))
        }
    }
}

/** Switch in the design colours (accent track, white thumb). The row handles the click. */
@Composable
fun SdSwitch(checked: Boolean, enabled: Boolean = true) {
    val p = SdTheme.palette
    Switch(
        checked = checked, onCheckedChange = null, enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedTrackColor = p.accent, checkedThumbColor = Color.White, checkedBorderColor = p.accent,
            uncheckedTrackColor = p.cardHigh, uncheckedThumbColor = p.textSecondary, uncheckedBorderColor = p.cardHigh,
        ),
    )
}

// ---------------------------------------------------------------- backdrop, time

/** Soft “blurred” colour glow used behind heroes and artwork placeholders; colours come from the palette (light/dark). */
fun Modifier.backdropGlow(base: Color? = null): Modifier = composed {
    val p = SdTheme.palette
    val fill = base ?: p.background
    this.drawBehind {
        drawRect(fill)
        drawRect(Brush.radialGradient(listOf(p.glowCool, Color.Transparent), center = Offset(size.width * 0.62f, size.height * 0.18f), radius = size.maxDimension * 0.55f))
        drawRect(Brush.radialGradient(listOf(p.accent.copy(alpha = 0.2f), Color.Transparent), center = Offset(size.width * 0.8f, size.height * 0.62f), radius = size.maxDimension * 0.42f))
        drawRect(Brush.radialGradient(listOf(p.glowWarm, Color.Transparent), center = Offset(size.width * 0.25f, size.height * 0.78f), radius = size.maxDimension * 0.3f))
    }
}

/** Logo-tinted tile background that keeps the right strength in light and dark mode. */
@Composable
fun tileTint(name: String): Color = logoColor(name).copy(alpha = SdTheme.palette.tileAlpha)

private const val SHARED_TICK_MS = 30_000L

/** One 30 s wall-clock ticker for the whole app (provided by the theme) instead of one coroutine per list row. */
val LocalNowTicker = androidx.compose.runtime.staticCompositionLocalOf<State<Long>?> { null }

@Composable
internal fun rememberNowTicker(): State<Long> = produceState(System.currentTimeMillis()) {
    while (true) {
        value = System.currentTimeMillis()
        delay(SHARED_TICK_MS)
    }
}

/** Wall clock that ticks every [intervalMs]; the default 30 s interval reads the shared ticker. */
@Composable
fun rememberNow(intervalMs: Long = SHARED_TICK_MS): State<Long> {
    val shared = LocalNowTicker.current
    if (intervalMs == SHARED_TICK_MS && shared != null) return shared
    return produceState(System.currentTimeMillis(), intervalMs) {
        while (true) {
            value = System.currentTimeMillis()
            delay(intervalMs)
        }
    }
}

/** HH:mm in the user's 12/24h preference. */
@Composable
fun formatClock(ms: Long): String {
    val ctx = LocalContext.current
    val fmt = remember(ctx) { DateFormat.getTimeFormat(ctx) }
    return fmt.format(Date(ms))
}

@Composable
fun ClockText(style: TextStyle = MaterialTheme.typography.titleLarge, color: Color = SdTheme.palette.textPrimary) {
    val now by rememberNow(1_000L)
    Text(formatClock(now), style = style, color = color)
}

object ProgramTime {
    fun progress(start: Long?, end: Long?, now: Long): Float =
        if (start == null || end == null || end <= start) 0f else ((now - start).toFloat() / (end - start)).coerceIn(0f, 1f)

    /** Whole minutes left, at least 1 while airing. */
    fun minutesLeft(end: Long?, now: Long): Int? = end?.let { ((it - now) / 60_000L).toInt().coerceAtLeast(1) }?.takeIf { end > now }
}
