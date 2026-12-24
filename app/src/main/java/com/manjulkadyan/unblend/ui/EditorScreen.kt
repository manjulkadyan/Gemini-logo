package com.manjulkadyan.unblend.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.manjulkadyan.unblend.Cleaned
import com.manjulkadyan.unblend.EditMode
import com.manjulkadyan.unblend.EditView
import com.manjulkadyan.unblend.EditorState
import com.manjulkadyan.unblend.FaceSpot
import com.manjulkadyan.unblend.Item
import com.manjulkadyan.unblend.Kind
import com.manjulkadyan.unblend.MainViewModel
import com.manjulkadyan.unblend.R
import com.manjulkadyan.unblend.Scan
import com.manjulkadyan.unblend.core.Detection
import com.manjulkadyan.unblend.core.Oval
import com.manjulkadyan.unblend.core.OverlayMark
import com.manjulkadyan.unblend.core.Removal
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun EditorScreen(vm: MainViewModel, id: Long) {
    val c = Ub.colors
    val item = vm.item(id)
    val e = vm.editor
    Column(Modifier.fillMaxSize().background(c.ground)) {
        AppBar(
            title = middleEllipsis(item?.name ?: "", 24),
            navigation = { UbIconButton(R.drawable.ic_back, stringResource(R.string.back), { vm.back() }) },
            actions = {
                UbIconButton(R.drawable.ic_undo, stringResource(R.string.undo), vm::undo, enabled = e?.canUndo == true)
                UbIconButton(R.drawable.ic_redo, stringResource(R.string.redo), vm::redo, enabled = e?.canRedo == true)
            },
        )
        if (item == null || e == null || e.loading) {
            Box(Modifier.weight(1f).fillMaxWidth().background(c.canvas), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.working), style = Ub.type.bodySm, color = c.onCanvas)
            }
            return@Column
        }
        val compare = e.view != EditView.EDIT && e.current?.cleaned != null
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (compare) CompareCanvas(item, e, e.view == EditView.CHANGES) else EditCanvas(vm, item, e)
        }
        Column(Modifier.fillMaxWidth().background(c.surface)) {
            Hairline()
            Column(Modifier.navigationBarsPadding().padding(Space.l)) {
                when {
                    compare -> ComparePanel(vm, item, e)
                    e.mode == EditMode.BRUSH -> BrushPanel(vm, e)
                    e.mode == EditMode.FACES -> FacesPanel(vm, item, e)
                    else -> AutoPanel(vm, item, e)
                }
            }
        }
    }
}

// Canvas: whole image, mark overlay, brush ------------------------------------

@Composable
private fun EditCanvas(vm: MainViewModel, item: Item, e: EditorState) {
    val c = Ub.colors
    val bmp = e.current?.image ?: return
    val image = remember(bmp) { bmp.asImageBitmap() }
    val d = item.mark
    val markArgb = c.mark.toArgb()
    val overlay = remember(d, markArgb) { d?.let { markOverlay(it, markArgb) } }
    val live = remember { mutableStateListOf<Offset>() }
    val brushing = e.mode == EditMode.BRUSH
    val facing = e.mode == EditMode.FACES
    var drawing by remember { mutableStateOf<Rect?>(null) }
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().background(c.canvas)) {
        val pad = with(density) { Space.l.toPx() }
        val boxW = constraints.maxWidth.toFloat()
        val boxH = constraints.maxHeight.toFloat()
        val scale = min((boxW - 2 * pad) / bmp.width, (boxH - 2 * pad) / bmp.height)
        val dstW = bmp.width * scale
        val dstH = bmp.height * scale
        val left = (boxW - dstW) / 2f
        val top = (boxH - dstH) / 2f
        fun toImage(p: Offset) = Pair((p.x - left) / scale, (p.y - top) / scale)
        // With gesture navigation the edge back swipe takes strokes near the screen sides, where the
        // mark usually sits. Android honours only 200dp of exclusion per edge, so keep a band of that
        // height across the canvas, centred on the mark when there is one, else on the image bottom.
        val band = with(density) { 200.dp.toPx() }
        val bandTop = (d?.let { top + (it.y + it.height / 2f) * scale - band / 2f } ?: (top + dstH - band))
            .coerceIn(0f, max(0f, boxH - band))
        val exclusion = Rect(0f, bandTop, boxW, min(boxH, bandTop + band))

        Canvas(
            Modifier.fillMaxSize()
                .then(if (brushing || facing) Modifier.systemGestureExclusion { exclusion } else Modifier)
                .pointerInput(brushing, scale, left, top) {
                    if (!brushing) return@pointerInput
                    detectDragGestures(
                        onDragStart = { live.clear(); live.add(it) },
                        onDrag = { change, _ -> live.add(change.position) },
                        onDragEnd = { vm.addStroke(live.map(::toImage)); live.clear() },
                        onDragCancel = { live.clear() },
                    )
                }
                .pointerInput(brushing, scale, left, top) {
                    if (!brushing) return@pointerInput
                    detectTapGestures { vm.addStroke(listOf(toImage(it))) }
                }
                .pointerInput(facing, scale, left, top) {
                    if (!facing) return@pointerInput
                    // An oval fills the box between where the finger went down and where it is now.
                    detectDragGestures(
                        onDragStart = { drawing = Rect(it, it) },
                        onDrag = { change, _ -> drawing = drawing?.let { Rect(it.topLeft, change.position) } },
                        onDragEnd = {
                            drawing?.let { d ->
                                val (x, y) = toImage(d.center)
                                vm.addFace(Oval(x, y, abs(d.width) / 2f / scale, abs(d.height) / 2f / scale))
                            }
                            drawing = null
                        },
                        onDragCancel = { drawing = null },
                    )
                }
                .pointerInput(facing, scale, left, top) {
                    if (!facing) return@pointerInput
                    detectTapGestures { p -> toImage(p).let { (x, y) -> vm.toggleFace(x, y) } }
                },
        ) {
            drawImage(
                image, dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                dstSize = IntSize(dstW.roundToInt(), dstH.roundToInt()), filterQuality = FilterQuality.Medium,
            )
            if (!brushing && !facing && d != null && overlay != null && e.showMark && e.current?.cleaned == null) {
                val x = left + d.x * scale
                val y = top + d.y * scale
                val sw = d.width * scale
                val sh = d.height * scale
                drawImage(
                    overlay, dstOffset = IntOffset(x.roundToInt(), y.roundToInt()),
                    dstSize = IntSize(max(1, sw.roundToInt()), max(1, sh.roundToInt())),
                )
                val inset = 4.dp.toPx()
                drawRect(
                    c.mark, topLeft = Offset(x - inset, y - inset),
                    size = androidx.compose.ui.geometry.Size(sw + 2 * inset, sh + 2 * inset),
                    style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))),
                )
            }
            if (brushing) {
                val width = max(2f, e.brushPx * scale)
                e.strokes.forEach { stroke ->
                    drawStroke(stroke.map { Offset(left + it.first * scale, top + it.second * scale) }, width, c.markFilm)
                }
                drawStroke(live.toList(), width, c.markFilm)
            }
            if (facing) {
                e.faces.orEmpty().forEach { drawFace(it, left, top, scale, c.mark, c.markFilm) }
                drawing?.let { r ->
                    val box = Rect(min(r.left, r.right), min(r.top, r.bottom), max(r.left, r.right), max(r.top, r.bottom))
                    drawOval(c.markFilm, box.topLeft, box.size)
                }
            }
        }
        val chip: Pair<String, Int>? = when {
            brushing -> null
            facing -> when (val n = e.faces?.count { !it.drawn }) {
                null -> stringResource(if (e.facesDownloading) R.string.faces_downloading else R.string.faces_looking)
                0 -> stringResource(if (e.facesFailed) R.string.faces_not_checked else R.string.faces_none)
                else -> pluralStringResource(R.plurals.faces_found, n, n)
            } to R.drawable.ic_face
            d != null -> stringResource(R.string.mark_found_at, placeLabel(placeOf(d.region, bmp.width, bmp.height))) to R.drawable.ic_find
            else -> stringResource(R.string.no_mark_found) to R.drawable.ic_not_found
        }
        if (chip != null) {
            CanvasChip(chip.first, Modifier.align(Alignment.TopStart).padding(Space.m), icon = chip.second)
        } else if (e.strokes.isNotEmpty()) {
            CanvasChip(
                pluralStringResource(R.plurals.brush_strokes, e.strokes.size, e.strokes.size, count(e.brushedPixels)),
                Modifier.align(Alignment.TopStart).padding(Space.m), icon = R.drawable.ic_brush,
            )
        }
    }
}

/** A filled red oval for a face that will be blurred, a dashed white one for a face left alone. */
private fun DrawScope.drawFace(face: FaceSpot, left: Float, top: Float, scale: Float, mark: Color, film: Color) {
    val o = face.oval
    val at = Offset(left + (o.cx - o.rx) * scale, top + (o.cy - o.ry) * scale)
    val size = androidx.compose.ui.geometry.Size(2 * o.rx * scale, 2 * o.ry * scale)
    if (face.on) {
        drawOval(film, at, size)
        drawOval(mark, at, size, style = Stroke(1.5.dp.toPx()))
    } else {
        val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
        // A dark line under the white one keeps it visible on bright skin.
        drawOval(Color.Black.copy(alpha = 0.5f), at, size, style = Stroke(3.dp.toPx(), pathEffect = dash))
        drawOval(Color.White, at, size, style = Stroke(1.5.dp.toPx(), pathEffect = dash))
    }
}

private fun DrawScope.drawStroke(points: List<Offset>, width: Float, color: Color) {
    if (points.isEmpty()) return
    if (points.size == 1) {
        drawCircle(color, radius = width / 2f, center = points[0])
        return
    }
    val path = Path().apply {
        moveTo(points[0].x, points[0].y)
        for (p in points.drop(1)) lineTo(p.x, p.y)
    }
    drawPath(path, color, style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** The logo shape tinted in the mark colour at half strength (mark-film). */
private fun markOverlay(d: OverlayMark, markArgb: Int): ImageBitmap {
    val a = d.alpha
    val peak = a.maxOrNull()?.takeIf { it > 0f } ?: 1f
    val rgb = markArgb and 0x00FFFFFF
    val px = IntArray(a.size) { i ->
        val alpha = ((a[i] / peak) * 128f).roundToInt().coerceIn(0, 255)
        (alpha shl 24) or rgb
    }
    return Bitmap.createBitmap(px, d.width, d.height, Bitmap.Config.ARGB_8888).asImageBitmap()
}

// Canvas: zoomed before/after -------------------------------------------------

@Composable
private fun CompareCanvas(item: Item, e: EditorState, changes: Boolean) {
    val c = Ub.colors
    val beforeBmp = e.original?.image ?: return
    val afterBmp = e.current?.image ?: return
    val cleaned = e.current?.cleaned ?: return
    val before = remember(beforeBmp) { beforeBmp.asImageBitmap() }
    val after = remember(afterBmp) { afterBmp.asImageBitmap() }
    val filmArgb = c.restoredFilm.toArgb()
    val filledOverlay = remember(cleaned, filmArgb) { filledOverlay(cleaned, filmArgb) }
    var split by remember { mutableFloatStateOf(0.5f) }
    var loupeOn by remember { mutableStateOf(false) }
    var loupe by remember { mutableStateOf<Offset?>(null) }
    val density = LocalDensity.current
    val r = cleaned.touched
    val markRegion = cleaned.region
    val iw = afterBmp.width
    val ih = afterBmp.height

    Column(Modifier.fillMaxSize().background(c.canvas)) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val pad = with(density) { Space.l.toPx() }
            val boxW = constraints.maxWidth - 2 * pad
            val boxH = constraints.maxHeight - 2 * pad
            // Crop around the mark; zoom tops out at 400% so the area stays readable.
            val regionMax = max(r.width, r.height).toFloat()
            var cropW = max(regionMax * 2.6f, boxW / 4f).coerceAtMost(iw.toFloat())
            var cropH = cropW * boxH / boxW
            if (cropH > ih) { cropH = ih.toFloat(); cropW = min(iw.toFloat(), cropH * boxW / boxH) }
            // Faces can be far apart: when the crop would cut some off, show the whole image.
            if (cropW < r.width || cropH < r.height) { cropW = iw.toFloat(); cropH = ih.toFloat() }
            val zoom = min(boxW / cropW, boxH / cropH)
            val cx = r.x + r.width / 2f
            val cy = r.y + r.height / 2f
            val sx = (cx - cropW / 2f).coerceIn(0f, iw - cropW).roundToInt()
            val sy = (cy - cropH / 2f).coerceIn(0f, ih - cropH).roundToInt()
            val src = IntSize(cropW.roundToInt().coerceAtMost(iw - sx), cropH.roundToInt().coerceAtMost(ih - sy))
            val dstW = src.width * zoom
            val dstH = src.height * zoom
            val left = pad + (boxW - dstW) / 2f
            val top = pad + (boxH - dstH) / 2f
            val quality = if (zoom >= 2f) FilterQuality.None else FilterQuality.Medium
            val dstOffset = IntOffset(left.roundToInt(), top.roundToInt())
            val dstSize = IntSize(dstW.roundToInt(), dstH.roundToInt())

            Canvas(
                Modifier.fillMaxSize()
                    .pointerInput(changes, loupeOn, left, dstW) {
                        if (changes) return@pointerInput
                        if (loupeOn) {
                            detectDragGestures(
                                onDragStart = { loupe = it },
                                onDrag = { change, _ -> loupe = change.position },
                            )
                        } else {
                            detectDragGestures { change, _ ->
                                split = ((change.position.x - left) / dstW).coerceIn(0f, 1f)
                            }
                        }
                    }
                    .pointerInput(changes, loupeOn) {
                        if (changes || !loupeOn) return@pointerInput
                        detectTapGestures { loupe = it }
                    },
            ) {
                if (changes) {
                    drawImage(after, IntOffset(sx, sy), src, dstOffset, dstSize, filterQuality = quality)
                    val ox = left + (markRegion.x - sx) * zoom
                    val oy = top + (markRegion.y - sy) * zoom
                    clipRect(left, top, left + dstW, top + dstH) {
                        if (filledOverlay != null) {
                            drawImage(
                                filledOverlay, dstOffset = IntOffset(ox.roundToInt(), oy.roundToInt()),
                                dstSize = IntSize((markRegion.width * zoom).roundToInt(), (markRegion.height * zoom).roundToInt()),
                                filterQuality = FilterQuality.None,
                            )
                        }
                        if (markRegion.width > 0) drawRect(
                            c.restored, topLeft = Offset(ox, oy),
                            size = androidx.compose.ui.geometry.Size(markRegion.width * zoom, markRegion.height * zoom),
                            style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))),
                        )
                        cleaned.faces.forEach { f ->
                            drawOval(
                                c.mark, topLeft = Offset(left + (f.x - sx) * zoom, top + (f.y - sy) * zoom),
                                size = androidx.compose.ui.geometry.Size(f.width * zoom, f.height * zoom),
                                style = Stroke(1.5.dp.toPx()),
                            )
                        }
                    }
                } else {
                    drawImage(before, IntOffset(sx, sy), src, dstOffset, dstSize, filterQuality = quality)
                    val divider = left + dstW * split
                    clipRect(left = divider, top = top, right = left + dstW, bottom = top + dstH) {
                        drawImage(after, IntOffset(sx, sy), src, dstOffset, dstSize, filterQuality = quality)
                    }
                    drawLine(Color.White, Offset(divider, top), Offset(divider, top + dstH), strokeWidth = 2.dp.toPx())
                    val lp = loupe
                    if (loupeOn && lp != null) {
                        drawLoupe(
                            image = if (lp.x < divider) before else after,
                            finger = lp,
                            imageX = sx + (lp.x - left) / zoom,
                            imageY = sy + (lp.y - top) / zoom,
                            scale = zoom * LOUPE_MAGNIFICATION,
                            ground = c.canvas,
                        )
                    }
                }
            }
            if (changes) {
                CanvasChip(stringResource(R.string.showing_changes), Modifier.align(Alignment.TopStart).padding(Space.m), icon = R.drawable.ic_eye)
            } else {
                CanvasChip(stringResource(R.string.before), Modifier.align(Alignment.TopStart).padding(Space.m))
                CanvasChip(stringResource(R.string.after), Modifier.align(Alignment.TopEnd).padding(Space.m))
                val handleX = with(density) { (left + dstW * split).toDp() - 20.dp }
                val handleY = with(density) { (top + dstH / 2f).toDp() - 20.dp }
                Box(
                    Modifier.align(Alignment.BottomEnd).padding(Space.s).clip(CircleShape).background(c.surface),
                ) {
                    UbIconButton(
                        R.drawable.ic_zoom, stringResource(R.string.loupe),
                        { loupeOn = !loupeOn; loupe = null }, toggled = loupeOn,
                    )
                }
                val handleLabel = stringResource(R.string.compare_handle, (split * 100).roundToInt())
                Box(
                    Modifier.offset(handleX, handleY).size(40.dp).clip(CircleShape).background(c.surface)
                        .border(1.dp, c.line, CircleShape)
                        .semantics { contentDescription = handleLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_compare_handle), null, tint = c.ink, modifier = Modifier.size(20.dp))
                }
            }
            val place = placeLabel(placeOf(r, iw, ih)).capitalised()
            val pct = (zoom * 100).roundToInt()
            Text(
                if (changes) stringResource(R.string.zoom_caption_short, place, pct) else stringResource(R.string.zoom_caption, place, pct),
                style = Ub.type.caption, color = c.onCanvas,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = Space.xs),
            )
        }
    }
}

private const val LOUPE_MAGNIFICATION = 3f

/**
 * A round magnifier above the finger. [imageX], [imageY] is the image pixel under the
 * finger and [scale] screen pixels per image pixel inside the loupe. Pixels stay square.
 */
private fun DrawScope.drawLoupe(
    image: ImageBitmap, finger: Offset, imageX: Float, imageY: Float, scale: Float, ground: Color,
) {
    val r = 56.dp.toPx()
    val center = Offset(
        finger.x.coerceIn(r, size.width - r),
        (finger.y - r - 32.dp.toPx()).coerceAtLeast(r),
    )
    val half = r / scale
    val srcX = (imageX - half).roundToInt().coerceIn(0, max(0, image.width - 1))
    val srcY = (imageY - half).roundToInt().coerceIn(0, max(0, image.height - 1))
    val srcW = (2 * half).roundToInt().coerceIn(1, image.width - srcX)
    val srcH = (2 * half).roundToInt().coerceIn(1, image.height - srcY)
    val circle = Path().apply { addOval(androidx.compose.ui.geometry.Rect(center, r)) }
    clipPath(circle) {
        drawRect(ground, topLeft = Offset(center.x - r, center.y - r), size = androidx.compose.ui.geometry.Size(2 * r, 2 * r))
        drawImage(
            image, IntOffset(srcX, srcY), IntSize(srcW, srcH),
            dstOffset = IntOffset((center.x - r).roundToInt(), (center.y - r).roundToInt()),
            dstSize = IntSize((srcW * scale).roundToInt(), (srcH * scale).roundToInt()),
            filterQuality = FilterQuality.None,
        )
    }
    drawCircle(Color.White, radius = r, center = center, style = Stroke(2.dp.toPx()))
}

/** Blue film over the pixels that were filled by estimate, region-sized. */
private fun filledOverlay(cleaned: Cleaned, filmArgb: Int): ImageBitmap? {
    if (cleaned.filled == 0 || cleaned.region.width == 0) return null
    val px = IntArray(cleaned.region.width * cleaned.region.height) { if (cleaned.filledMask.getOrElse(it) { false }) filmArgb else 0 }
    return Bitmap.createBitmap(px, cleaned.region.width, cleaned.region.height, Bitmap.Config.ARGB_8888).asImageBitmap()
}

// Panels ---------------------------------------------------------------------

@Composable
private fun ModeSwitch(vm: MainViewModel, item: Item, e: EditorState) {
    Segmented(
        options = listOf(stringResource(R.string.mode_auto), stringResource(R.string.mode_brush), stringResource(R.string.mode_faces)),
        selected = e.mode.ordinal,
        onSelect = { vm.setMode(EditMode.entries[it]) },
        enabled = EditMode.entries.map { !e.working && (it == EditMode.AUTO || item.kind == Kind.IMAGE) },
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(Space.m))
}

@Composable
private fun AutoPanel(vm: MainViewModel, item: Item, e: EditorState) {
    val c = Ub.colors
    ModeSwitch(vm, item, e)
    val m = item.mark
    val d = item.detection
    if (m != null) {
        val text = when {
            d == null -> stringResource(R.string.match_video_learned, m.width, m.height)
            item.kind == Kind.VIDEO -> stringResource(R.string.match_video, d.size)
            d.match == Detection.Match.RESIZED -> stringResource(R.string.match_resized, d.size)
            d.match == Detection.Match.CROPPED -> stringResource(R.string.match_cropped, d.size)
            else -> stringResource(R.string.match_original, d.size)
        }
        Text(text, style = Ub.type.bodySm, color = c.inkMuted)
        SourceWarning(item)
        if (item.keptOriginal) {
            Spacer(Modifier.height(Space.s))
            StatusLine(R.drawable.ic_alert, stringResource(R.string.kept_original_short), c.mark)
        }
        val spots = (item.scan as? Scan.Found)?.candidates.orEmpty()
        if (spots.size > 1 && e.current?.cleaned == null) {
            Spacer(Modifier.height(Space.s))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.spot_n_of_m, spots.indexOf(d) + 1, spots.size),
                    style = Ub.type.label, color = c.ink, modifier = Modifier.weight(1f),
                )
                QuietButton(stringResource(R.string.next_spot), vm::nextSpot, enabled = !e.working)
            }
        }
        Spacer(Modifier.height(Space.m))
        if (e.working) {
            val p = e.progress
            Text(
                if (p != null) stringResource(R.string.removing_video, (p * 100).roundToInt()) else stringResource(R.string.working),
                style = Ub.type.caption, color = c.inkMuted,
            )
            Spacer(Modifier.height(Space.xs))
            ThinProgress(p ?: 0.5f)
            Spacer(Modifier.height(Space.m))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            UbIconButton(R.drawable.ic_compare, stringResource(R.string.compare), vm::toggleMarkOverlay, toggled = !e.showMark)
            Spacer(Modifier.width(Space.s))
            PrimaryButton(stringResource(R.string.remove_mark), vm::removeMark, Modifier.weight(1f), enabled = !e.working)
        }
    } else {
        Text(stringResource(R.string.no_mark_found), style = Ub.type.bodyStrong, color = c.ink)
        Spacer(Modifier.height(Space.xs))
        if (item.kind == Kind.VIDEO) {
            Text(stringResource(R.string.no_mark_body_video), style = Ub.type.bodySm, color = c.inkMuted)
        } else {
            Text(stringResource(R.string.no_mark_body), style = Ub.type.bodySm, color = c.inkMuted)
            Spacer(Modifier.height(Space.m))
            PrimaryButton(stringResource(R.string.brush_the_mark), { vm.setMode(EditMode.BRUSH) }, Modifier.fillMaxWidth(), icon = R.drawable.ic_brush)
        }
    }
}

@Composable
private fun BrushPanel(vm: MainViewModel, e: EditorState) {
    val c = Ub.colors
    val item = vm.item(e.id) ?: return
    ModeSwitch(vm, item, e)
    Text(
        if (e.strokes.isEmpty()) stringResource(R.string.brush_hint)
        else pluralStringResource(R.plurals.brush_strokes, e.strokes.size, e.strokes.size, count(e.brushedPixels)),
        style = Ub.type.bodySm, color = c.inkMuted,
    )
    Spacer(Modifier.height(Space.s))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.brush_size), style = Ub.type.label, color = c.ink, modifier = Modifier.weight(1f))
        Text(stringResource(R.string.brush_px, e.brushPx.roundToInt()), style = Ub.type.label, color = c.inkMuted)
    }
    var size by remember(e.id) { mutableStateOf(e.brushPx) }
    Slider(
        value = size, onValueChange = { size = it }, onValueChangeFinished = { vm.setBrushSize(size) },
        valueRange = 8f..128f,
        colors = SliderDefaults.colors(thumbColor = c.ink, activeTrackColor = c.ink, inactiveTrackColor = c.line),
    )
    Spacer(Modifier.height(Space.s))
    Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        SecondaryButton(stringResource(R.string.clear), vm::clearStrokes, Modifier.weight(1f), enabled = e.strokes.isNotEmpty() && !e.working)
        PrimaryButton(stringResource(R.string.fill_brushed_area), vm::fillBrushed, Modifier.weight(1.4f), enabled = e.strokes.isNotEmpty() && !e.working)
    }
}

@Composable
private fun FacesPanel(vm: MainViewModel, item: Item, e: EditorState) {
    val c = Ub.colors
    ModeSwitch(vm, item, e)
    val faces = e.faces
    Text(
        stringResource(if (faces != null && faces.isEmpty()) R.string.faces_none_body else R.string.faces_hint),
        style = Ub.type.bodySm, color = c.inkMuted,
    )
    Spacer(Modifier.height(Space.m))
    if (faces == null || e.working) {
        val status = when {
            e.facesDownloading -> R.string.faces_downloading
            faces == null -> R.string.faces_looking
            else -> R.string.working
        }
        Text(stringResource(status), style = Ub.type.caption, color = c.inkMuted)
        Spacer(Modifier.height(Space.xs))
        ThinProgress(0.5f)
        Spacer(Modifier.height(Space.m))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        val all = !faces.isNullOrEmpty() && e.facesOn == faces.size
        if (e.facesFailed) SecondaryButton(stringResource(R.string.retry), vm::findFaces, Modifier.weight(1f), enabled = !e.working)
        else SecondaryButton(
            stringResource(if (all) R.string.faces_select_none else R.string.faces_select_all), { vm.selectAllFaces(!all) },
            Modifier.weight(1f), enabled = !faces.isNullOrEmpty() && !e.working,
        )
        PrimaryButton(
            if (e.facesOn == 0) stringResource(R.string.blur_faces_none) else pluralStringResource(R.plurals.blur_faces, e.facesOn, e.facesOn),
            vm::blurFaces, Modifier.weight(1.4f), enabled = e.facesOn > 0 && !e.working,
        )
    }
}

@Composable
private fun ComparePanel(vm: MainViewModel, item: Item, e: EditorState) {
    val c = Ub.colors
    val cleaned = e.current?.cleaned ?: return
    // Keeps the brush in reach after a removal, to touch up what it left behind.
    if (item.kind == Kind.IMAGE) ModeSwitch(vm, item, e)
    if (cleaned.faces.isNotEmpty()) {
        StatusLine(R.drawable.ic_face, pluralStringResource(R.plurals.faces_blurred, cleaned.faces.size, cleaned.faces.size), c.restored, strong = true)
        Spacer(Modifier.height(Space.xs))
        Text(stringResource(R.string.faces_blurred_body), style = Ub.type.bodySm, color = c.inkMuted)
        Spacer(Modifier.height(Space.s))
    }
    if (!cleaned.facesOnly) RemovalResult(item, cleaned)
    SourceWarning(item)
    if (e.view == EditView.CHANGES && !cleaned.facesOnly) {
        Spacer(Modifier.height(Space.s))
        Row(verticalAlignment = Alignment.CenterVertically) {
            LegendSwatch(dashed = true)
            Spacer(Modifier.width(Space.s))
            Text(stringResource(R.string.legend_exact), style = Ub.type.caption, color = c.ink)
            Spacer(Modifier.width(Space.l))
            LegendSwatch(dashed = false)
            Spacer(Modifier.width(Space.s))
            Text(stringResource(R.string.legend_estimate), style = Ub.type.caption, color = c.ink)
        }
    }
    Spacer(Modifier.height(Space.m))
    // Blurring faces first must not leave the mark without a way to remove it.
    if (item.kind == Kind.IMAGE && item.markLeft) {
        SecondaryButton(stringResource(R.string.remove_mark), vm::removeMark, Modifier.fillMaxWidth(), enabled = !e.working)
        Spacer(Modifier.height(Space.s))
    }
    QuotaBar(vm, listOf(item.id))
    Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
        UbIconButton(
            R.drawable.ic_eye, stringResource(R.string.show_changes), vm::toggleChanges,
            toggled = e.view == EditView.CHANGES,
        )
        UbIconButton(R.drawable.ic_share, stringResource(R.string.share), { vm.share(item.id) })
        if (item.kind == Kind.IMAGE) {
            UbIconButton(R.drawable.ic_copy, stringResource(R.string.copy_image), { vm.copy(item.id) })
        }
        PrimaryButton(stringResource(R.string.save_copy), { vm.requestSave(listOf(item.id)) }, Modifier.weight(1f), icon = R.drawable.ic_save)
    }
}

@Composable
private fun RemovalResult(item: Item, cleaned: Cleaned) {
    val c = Ub.colors
    val (icon, title) = when (cleaned.method) {
        Removal.Method.EXACT -> R.drawable.ic_check to stringResource(R.string.removed_exactly)
        Removal.Method.PARTLY_ESTIMATED -> R.drawable.ic_estimate to stringResource(R.string.removed_partly)
        Removal.Method.ESTIMATED -> R.drawable.ic_estimate to stringResource(R.string.removed_estimated)
    }
    StatusLine(icon, title, c.restored, strong = true)
    Spacer(Modifier.height(Space.xs))
    val body = when {
        item.kind == Kind.VIDEO && item.mark?.learned == true -> stringResource(R.string.removed_video_learned_body)
        item.kind == Kind.VIDEO -> stringResource(R.string.removed_video_body)
        cleaned.method == Removal.Method.EXACT -> stringResource(R.string.removed_exactly_body, count(cleaned.changed))
        cleaned.method == Removal.Method.PARTLY_ESTIMATED -> stringResource(R.string.removed_partly_body, count(cleaned.filled), count(cleaned.changed))
        else -> stringResource(R.string.removed_estimated_body, count(cleaned.filled))
    }
    Text(body, style = Ub.type.bodySm, color = c.inkMuted)
    if (item.kind == Kind.IMAGE && cleaned.method != Removal.Method.ESTIMATED && cleaned.changed > 0) {
        Spacer(Modifier.height(Space.s))
        ExactBadge(exactShare(cleaned.changed, cleaned.filled))
    }
}

/**
 * Share of changed pixels that were restored exactly, rounded down to 0.1 %, so it
 * reads 100 % only when nothing was filled by estimate.
 */
internal fun exactShare(changed: Int, filled: Int): Float {
    if (changed <= 0) return 0f
    val permille = ((changed - filled).coerceAtLeast(0).toLong() * 1000 / changed).toInt()
    return permille / 10f
}

@Composable
private fun ExactBadge(percent: Float) {
    val c = Ub.colors
    val label = if (percent >= 100f) "100" else String.format(java.util.Locale.getDefault(), "%.1f", percent)
    Row(
        Modifier.clip(RoundedCornerShape(Radius.control)).border(1.dp, c.restored, RoundedCornerShape(Radius.control))
            .padding(horizontal = Space.s, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_check), null, tint = c.restored, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(Space.xs))
        Text(stringResource(R.string.exact_badge, label), style = Ub.type.caption, color = c.restored)
    }
}

/** One line when this copy is not the untouched download, so traces may remain. */
@Composable
private fun SourceWarning(item: Item) {
    val src = item.source
    val text = when {
        src.screenshot -> stringResource(R.string.warn_screenshot)
        src.messenger != null -> stringResource(R.string.warn_messenger, src.messenger)
        src.recompressed -> stringResource(R.string.warn_jpeg, src.jpegQuality ?: 0)
        else -> return
    }
    Spacer(Modifier.height(Space.s))
    StatusLine(R.drawable.ic_info, text, Ub.colors.inkMuted)
}

