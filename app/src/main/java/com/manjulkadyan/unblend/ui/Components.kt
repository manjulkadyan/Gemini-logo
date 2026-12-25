package com.manjulkadyan.unblend.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.manjulkadyan.unblend.R
import kotlin.math.max

private val ControlShape = RoundedCornerShape(Radius.control)

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
) {
    val c = Ub.colors
    ButtonBase(text, onClick, modifier, icon, enabled, bg = c.ink, fg = c.onInk, border = null)
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    toggled: Boolean = false,
) {
    val c = Ub.colors
    ButtonBase(
        text, onClick, modifier, icon, enabled,
        bg = if (toggled) c.sunken else Color.Transparent, fg = c.ink,
        border = BorderStroke(1.dp, c.lineStrong),
    )
}

/**
 * Fades what is disabled. Unlike `alpha`, which adds nothing at 1, the layer is always there. When it
 * came and went, a button that became enabled lost its background and border until the next redraw.
 */
private fun Modifier.dimmed(on: Boolean, to: Float = 0.4f): Modifier = graphicsLayer { alpha = if (on) to else 1f }

@Composable
private fun ButtonBase(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    @DrawableRes icon: Int?,
    enabled: Boolean,
    bg: Color,
    fg: Color,
    border: BorderStroke?,
) {
    Row(
        modifier = modifier
            .heightIn(min = Size.button)
            .clip(ControlShape)
            .background(bg)
            .then(if (border != null) Modifier.border(border, ControlShape) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .dimmed(!enabled)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Space.s))
        }
        Text(text, style = Ub.type.label, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Box(
        modifier = modifier
            .heightIn(min = Size.button)
            .clip(ControlShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .dimmed(!enabled)
            .padding(horizontal = Space.m),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Ub.type.label.copy(textDecoration = TextDecoration.Underline), color = Ub.colors.ink)
    }
}

@Composable
fun UbIconButton(
    @DrawableRes icon: Int,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    toggled: Boolean = false,
    tint: Color = Ub.colors.ink,
) {
    val c = Ub.colors
    val bg by animateColorAsState(if (toggled) c.ink else Color.Transparent, tween(Motion.SHORT, easing = Motion.easing), label = "toggle")
    Box(
        modifier = modifier
            .size(Size.touch)
            .clip(ControlShape)
            .background(bg)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(icon), contentDescription = null,
            tint = if (toggled) c.onInk else tint,
            modifier = Modifier.size(Size.icon).dimmed(!enabled, 0.35f),
        )
    }
}

/** 56 dp surface bar with a hairline under it. */
@Composable
fun AppBar(
    title: String,
    modifier: Modifier = Modifier,
    navigation: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val c = Ub.colors
    Column(modifier.fillMaxWidth().background(c.surface).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().height(Size.bar).padding(horizontal = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (navigation != null) navigation() else Spacer(Modifier.width(Space.m))
            Text(
                title, style = Ub.type.heading, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = Space.xs),
            )
            actions()
        }
        Hairline()
    }
}

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(Ub.colors.line))
}

/** Icon + text line used for what Unblend found. */
@Composable
fun StatusLine(
    @DrawableRes icon: Int,
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    strong: Boolean = false,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = if (strong) Ub.type.bodyStrong else Ub.type.bodySm, color = color)
    }
}

/**
 * Segmented control (such as Auto | By hand). The segments are equally wide while the labels fit.
 * Long labels take room from short ones, and when that is not enough the control scrolls sideways.
 */
// Still experimental in the release build. The debug build gets a newer Compose from ui-tooling.
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Segmented(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: List<Boolean> = options.map { true },
) {
    val c = Ub.colors
    val shown = remember { BringIntoViewRequester() }
    LaunchedEffect(selected) { shown.bringIntoView() }
    BoxWithConstraints(
        modifier
            .height(40.dp)
            .clip(ControlShape)
            .border(1.dp, c.lineStrong, ControlShape),
    ) {
        val room = constraints.maxWidth
        Layout(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            content = {
                options.forEachIndexed { i, label ->
                    val on = i == selected
                    val bg by animateColorAsState(if (on) c.ink else Color.Transparent, tween(Motion.SHORT, easing = Motion.easing), label = "seg")
                    Box(
                        Modifier
                            .then(if (on) Modifier.bringIntoViewRequester(shown) else Modifier)
                            .background(bg)
                            .clickable(enabled = enabled[i], role = Role.Tab) { onSelect(i) }
                            .dimmed(!enabled[i])
                            .padding(horizontal = Space.xs),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(label, style = Ub.type.label, color = if (on) c.onInk else c.ink, maxLines = 1, softWrap = false)
                    }
                }
            },
        ) { segments, box ->
            val height = box.maxHeight
            val needed = segments.map { it.maxIntrinsicWidth(height) }
            val spare = max(0, room - needed.sum())
            val widths = segments.indices.map { i ->
                // Whole pixels, with the rounding spread so the segments fill the room exactly.
                if (needed.max() * segments.size <= room) room * (i + 1) / segments.size - room * i / segments.size
                else needed[i] + spare * (i + 1) / segments.size - spare * i / segments.size
            }
            val placed = segments.mapIndexed { i, s -> s.measure(Constraints.fixed(widths[i], height)) }
            layout(widths.sum(), height) {
                var x = 0
                placed.forEach { it.placeRelative(x, 0); x += it.width }
            }
        }
    }
}

/** Sunken note that tells the person the file is still AI-made. */
@Composable
fun ProvenanceNote(modifier: Modifier = Modifier) {
    val c = Ub.colors
    Row(
        modifier.fillMaxWidth().clip(ControlShape).background(c.sunken).padding(Space.m),
    ) {
        Icon(painterResource(R.drawable.ic_info), contentDescription = null, tint = c.ink, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(Space.m))
        Column {
            Text(androidx.compose.ui.res.stringResource(R.string.provenance_title), style = Ub.type.bodyStrong, color = c.ink)
            Spacer(Modifier.height(2.dp))
            Text(androidx.compose.ui.res.stringResource(R.string.provenance_body), style = Ub.type.bodySm, color = c.inkMuted)
        }
    }
}

/** Small label chip on the grey canvas. */
@Composable
fun CanvasChip(text: String, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, iconTint: Color? = null) {
    val c = Ub.colors
    Row(
        modifier
            .clip(ControlShape)
            .background(Color(0xB3000000))
            .padding(horizontal = Space.s, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), null, tint = iconTint ?: Color.White, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(Space.xs))
        }
        Text(text, style = Ub.type.caption, color = Color.White)
    }
}

/** Thin determinate progress bar, 2 dp. */
@Composable
fun ThinProgress(progress: Float, modifier: Modifier = Modifier, height: Dp = 2.dp) {
    val c = Ub.colors
    Box(modifier.fillMaxWidth().height(height).background(c.line)) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(height).background(c.ink))
    }
}

/** Placeholder row for the empty home list: square thumb and two plain bars. */
@Composable
fun SkeletonRow(titleWidth: Float = 0.6f, detailWidth: Float = 0.4f, modifier: Modifier = Modifier) {
    val c = Ub.colors
    Row(
        // Decorative only, so screen readers skip it.
        modifier.fillMaxWidth().clearAndSetSemantics {}.padding(horizontal = Space.l, vertical = Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(Size.thumb).background(c.sunken.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
            Icon(
                painterResource(R.drawable.ic_image), contentDescription = null,
                tint = c.ink.copy(alpha = 0.25f), modifier = Modifier.size(24.dp),
            )
        }
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            Box(Modifier.fillMaxWidth(titleWidth).height(12.dp).background(c.sunken.copy(alpha = 0.6f)))
            Spacer(Modifier.height(Space.s))
            Box(Modifier.fillMaxWidth(detailWidth).height(10.dp).background(c.sunken.copy(alpha = 0.6f)))
        }
    }
}

/** Square used in the changes legend: dashed outline or blue fill. */
@Composable
fun LegendSwatch(dashed: Boolean, modifier: Modifier = Modifier) {
    val c = Ub.colors
    Canvas(modifier.size(14.dp)) {
        if (dashed) {
            drawRect(
                c.restored, style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 3f))),
            )
        } else {
            drawRect(c.restoredFilm)
            drawRect(c.restored, style = Stroke(1.dp.toPx()))
        }
    }
}

/** Grey checkerboard drawn behind images with transparency. */
fun Modifier.checker(a: Color, b: Color, cell: Dp = 8.dp): Modifier = drawBehind {
    val s = cell.toPx()
    drawRect(a)
    var y = 0f
    var row = 0
    while (y < size.height) {
        var x = if (row % 2 == 0) 0f else s
        while (x < size.width) {
            drawRect(b, topLeft = Offset(x, y), size = androidx.compose.ui.geometry.Size(s, s))
            x += 2 * s
        }
        y += s
        row++
    }
}

/** Shortens a long file name in the middle so the extension stays visible. */
fun middleEllipsis(name: String, max: Int = 30): String {
    if (name.length <= max) return name
    val tail = max / 2 - 1
    val head = max - tail - 1
    return name.take(head) + "…" + name.takeLast(tail)
}

/** Settings-style row: title, value, optional chevron. */
@Composable
fun SettingRow(title: String, value: String?, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val c = Ub.colors
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = Space.l, vertical = Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Ub.type.bodyStrong, color = c.ink)
            if (value != null) Text(value, style = Ub.type.bodySm, color = c.inkMuted)
        }
        if (onClick != null) {
            Icon(painterResource(R.drawable.ic_chevron), null, tint = c.inkMuted, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text, style = Ub.type.caption, color = Ub.colors.inkMuted,
        modifier = modifier.padding(start = Space.l, end = Space.l, top = Space.xl, bottom = Space.xs),
    )
}
