package com.manjulkadyan.unblend.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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
import com.manjulkadyan.unblend.MarkTool
import com.manjulkadyan.unblend.R
import com.manjulkadyan.unblend.Scan
import com.manjulkadyan.unblend.TextSearch
import com.manjulkadyan.unblend.core.Detection
import com.manjulkadyan.unblend.core.MarkPoint
import com.manjulkadyan.unblend.core.MarkShape
import com.manjulkadyan.unblend.core.MovingArea
import com.manjulkadyan.unblend.core.Oval
import com.manjulkadyan.unblend.core.OverlayMark
import com.manjulkadyan.unblend.core.Removal
import com.manjulkadyan.unblend.core.TextBox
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
                if (item?.kind == Kind.IMAGE) {
                    UbIconButton(R.drawable.ic_info, stringResource(R.string.hidden_data), { vm.openPhotoData(id) })
                }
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
            when {
                compare && e.view == EditView.PLAY -> PlayCanvas(vm, item, e.current!!.cleaned!!.file)
                compare -> CompareCanvas(item, e, e.view == EditView.CHANGES)
                else -> EditCanvas(vm, item, e)
            }
        }
        Column(Modifier.fillMaxWidth().background(c.surface)) {
            Hairline()
            Column(Modifier.navigationBarsPadding().padding(Space.l)) {
                when {
                    compare -> ComparePanel(vm, item, e)
                    e.mode == EditMode.BRUSH -> BrushPanel(vm, item, e)
                    e.mode == EditMode.OBJECT -> ObjectPanel(vm, item, e)
                    e.mode == EditMode.TEXT -> TextPanel(vm, item, e)
                    e.mode == EditMode.FACES -> FacesPanel(vm, item, e)
                    else -> AutoPanel(vm, item, e)
                }
            }
        }
    }
}

// Canvas: whole image, mark overlay, brush, tapped objects ------------------------------------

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
    val picking = e.mode == EditMode.OBJECT
    val filmArgb = c.markFilm.toArgb()
    val picked = remember(e.objects, filmArgb) { e.objects.map { it.area to maskOverlay(it.area.mask, it.area.region.width, it.area.region.height, filmArgb) } }
    val text = if (e.mode == EditMode.TEXT) e.text as? TextSearch.Found else null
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
        fun toImage(p: Offset) = MarkPoint((p.x - left) / scale, (p.y - top) / scale)
        val minBox = with(density) { 6.dp.toPx() }
        /** What the finger drew, in image pixels. Null for a box too small to be meant. */
        fun toShape(points: List<Offset>): MarkShape? = when {
            points.isEmpty() -> null
            e.tool != MarkTool.BOX -> MarkShape.Stroke(points.map(::toImage), e.brushPx / 2f, erase = e.tool == MarkTool.ERASER)
            abs(points.last().x - points[0].x) < minBox || abs(points.last().y - points[0].y) < minBox -> null
            else -> MarkShape.Box(toImage(points[0]), toImage(points.last()))
        }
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
                .pointerInput(brushing, e.tool, e.brushPx, scale, left, top) {
                    if (!brushing) return@pointerInput
                    awaitEachGesture {
                        live.clear()
                        val down = awaitFirstDown()
                        live.add(down.position)
                        val finished = drag(down.id) { live.add(it.position); it.consume() }
                        if (finished) toShape(live)?.let(vm::addShape)
                        live.clear()
                    }
                }
                .pointerInput(picking, scale, left, top) {
                    if (!picking) return@pointerInput
                    detectTapGestures { p -> toImage(p).let { vm.tapObject(it.x, it.y) } }
                }
                .pointerInput(text?.boxes, scale, left, top) {
                    val boxes = text?.boxes ?: return@pointerInput
                    detectTapGestures { p ->
                        val q = toImage(p)
                        // Small lines are hard to hit, so a near miss counts too. An exact hit wins.
                        val near = 16.dp.toPx() / scale
                        val hit = boxes.indexOfFirst { it.contains(q.x, q.y) }.takeIf { it >= 0 }
                            ?: boxes.indexOfFirst { it.contains(q.x, q.y, near) }
                        if (hit >= 0) vm.toggleText(hit)
                    }
                }
                .pointerInput(facing, scale, left, top) {
                    if (!facing) return@pointerInput
                    // An oval fills the box between where the finger went down and where it is now.
                    detectDragGestures(
                        onDragStart = { drawing = Rect(it, it) },
                        onDrag = { change, _ -> drawing = drawing?.let { Rect(it.topLeft, change.position) } },
                        onDragEnd = {
                            drawing?.let { d ->
                                val at = toImage(d.center)
                                vm.addFace(Oval(at.x, at.y, abs(d.width) / 2f / scale, abs(d.height) / 2f / scale))
                            }
                            drawing = null
                        },
                        onDragCancel = { drawing = null },
                    )
                }
                .pointerInput(facing, scale, left, top) {
                    if (!facing) return@pointerInput
                    detectTapGestures { p -> toImage(p).let { vm.toggleFace(it.x, it.y) } }
                },
        ) {
            drawImage(
                image, dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                dstSize = IntSize(dstW.roundToInt(), dstH.roundToInt()), filterQuality = FilterQuality.Medium,
            )
            if (e.mode == EditMode.AUTO && d != null && overlay != null && e.showMark && e.current?.cleaned == null) {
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
                    size = Size(sw + 2 * inset, sh + 2 * inset),
                    style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))),
                )
            }
            if (picking) {
                picked.forEach { (o, film) ->
                    drawImage(
                        film, dstOffset = IntOffset((left + o.region.x * scale).roundToInt(), (top + o.region.y * scale).roundToInt()),
                        dstSize = IntSize(max(1, (o.region.width * scale).roundToInt()), max(1, (o.region.height * scale).roundToInt())),
                    )
                }
                e.tap?.let { drawCircle(c.mark, 14.dp.toPx(), Offset(left + it.first * scale, top + it.second * scale), style = Stroke(2.dp.toPx())) }
            }
            text?.boxes?.forEachIndexed { i, box ->
                val outline = outline(box) { x, y -> Offset(left + x * scale, top + y * scale) }
                val on = i in text.selected
                if (on) drawPath(outline, c.markFilm)
                drawPath(
                    outline, if (on) c.mark else c.onCanvas,
                    style = Stroke(1.5.dp.toPx(), pathEffect = if (on) null else PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))),
                )
            }
            if (facing) {
                e.faces.orEmpty().forEach { drawFace(it, left, top, scale, c.mark, c.markFilm) }
                drawing?.let { r ->
                    val box = Rect(min(r.left, r.right), min(r.top, r.bottom), max(r.left, r.right), max(r.top, r.bottom))
                    drawOval(c.markFilm, box.topLeft, box.size)
                }
            }
        }
        if (brushing) {
            // A layer of its own, so the eraser clears the film and not the picture, and
            // overlapping shapes keep one even tint.
            Canvas(
                Modifier.fillMaxSize()
                    .graphicsLayer(alpha = c.markFilm.alpha, compositingStrategy = CompositingStrategy.Offscreen),
            ) {
                clipRect(left, top, left + dstW, top + dstH) {
                    val film = c.markFilm.copy(alpha = 1f)
                    fun toCanvas(p: MarkPoint) = Offset(left + p.x * scale, top + p.y * scale)
                    (e.shapes + listOfNotNull(toShape(live))).forEach { s ->
                        when (s) {
                            is MarkShape.Box -> drawRect(film, toCanvas(s.a), Size(s.b.x - s.a.x, s.b.y - s.a.y) * scale)
                            is MarkShape.Stroke -> drawStroke(
                                s.points.map(::toCanvas), max(2f, s.radius * 2 * scale), film,
                                if (s.erase) BlendMode.Clear else BlendMode.SrcOver,
                            )
                        }
                    }
                }
            }
        }
        val chip: Pair<String, Int>? = when {
            facing -> when (val n = e.faces?.count { !it.drawn }) {
                null -> stringResource(if (e.facesDownloading) R.string.faces_downloading else R.string.faces_looking)
                0 -> stringResource(if (e.facesFailed) R.string.faces_not_checked else R.string.faces_none)
                else -> pluralStringResource(R.plurals.faces_found, n, n)
            } to R.drawable.ic_face
            e.mode != EditMode.AUTO -> null
            d != null -> stringResource(R.string.mark_found_at, placeLabel(placeOf(d.region, bmp.width, bmp.height))) to R.drawable.ic_find
            else -> stringResource(R.string.no_mark_found) to R.drawable.ic_not_found
        }
        if (chip != null) {
            CanvasChip(chip.first, Modifier.align(Alignment.TopStart).padding(Space.m), icon = chip.second)
        } else if (brushing && e.shapes.isNotEmpty()) {
            CanvasChip(
                stringResource(R.string.marked_pixels, count(e.markedPixels)),
                Modifier.align(Alignment.TopStart).padding(Space.m), icon = R.drawable.ic_brush,
            )
        } else if (picking && (e.tap != null || e.objects.isNotEmpty())) {
            CanvasChip(
                if (e.tap != null) stringResource(R.string.object_finding)
                else pluralStringResource(R.plurals.objects_selected, e.objects.size, e.objects.size),
                Modifier.align(Alignment.TopStart).padding(Space.m), icon = R.drawable.ic_object,
            )
        }
    }
}

private fun outline(box: TextBox, toScreen: (Float, Float) -> Offset) = Path().apply {
    for (i in 0..3) {
        val p = toScreen(box.x(i), box.y(i))
        if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
    }
    close()
}

/** A filled red oval for a face that will be blurred, a dashed white one for a face left alone. */
private fun DrawScope.drawFace(face: FaceSpot, left: Float, top: Float, scale: Float, mark: Color, film: Color) {
    val o = face.oval
    val at = Offset(left + (o.cx - o.rx) * scale, top + (o.cy - o.ry) * scale)
    val size = Size(2 * o.rx * scale, 2 * o.ry * scale)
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

private fun DrawScope.drawStroke(points: List<Offset>, width: Float, color: Color, blend: BlendMode) {
    if (points.isEmpty()) return
    if (points.size == 1) {
        drawCircle(color, radius = width / 2f, center = points[0], blendMode = blend)
        return
    }
    val path = Path().apply {
        moveTo(points[0].x, points[0].y)
        for (p in points.drop(1)) lineTo(p.x, p.y)
    }
    drawPath(path, color, style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round), blendMode = blend)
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
                            size = Size(markRegion.width * zoom, markRegion.height * zoom),
                            style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))),
                        )
                        cleaned.faces.forEach { f ->
                            drawOval(
                                c.mark, topLeft = Offset(left + (f.x - sx) * zoom, top + (f.y - sy) * zoom),
                                size = Size(f.width * zoom, f.height * zoom),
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
        drawRect(ground, topLeft = Offset(center.x - r, center.y - r), size = Size(2 * r, 2 * r))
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
    return maskOverlay(cleaned.filledMask, cleaned.region.width, cleaned.region.height, filmArgb)
}

private fun maskOverlay(mask: BooleanArray, width: Int, height: Int, filmArgb: Int): ImageBitmap {
    val px = IntArray(width * height) { if (mask.getOrElse(it) { false }) filmArgb else 0 }
    return Bitmap.createBitmap(px, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()
}

// Panels ---------------------------------------------------------------------

@Composable
private fun ModeSwitch(vm: MainViewModel, item: Item, e: EditorState) {
    val modes = EditMode.entries.filter { item.kind == Kind.IMAGE || !it.photoOnly }
    Segmented(
        options = modes.map {
            stringResource(
                when (it) {
                    EditMode.AUTO -> R.string.mode_auto
                    EditMode.BRUSH -> R.string.mode_by_hand
                    EditMode.OBJECT -> R.string.mode_object
                    EditMode.TEXT -> R.string.mode_text
                    EditMode.FACES -> R.string.mode_faces
                },
            )
        },
        selected = modes.indexOf(e.mode),
        onSelect = { vm.setMode(modes[it]) },
        enabled = modes.map { !e.working },
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(Space.m))
}

/** Progress of the removal that is running, if any. */
@Composable
private fun WorkingLine(video: Boolean, e: EditorState) {
    if (!e.working) return
    val p = e.progress
    Text(
        when {
            // Filling an image takes a moment only, so the bar is enough.
            p == null || !video -> stringResource(R.string.working)
            e.finding -> stringResource(R.string.finding_mark, (p * 100).roundToInt())
            else -> stringResource(R.string.removing_video, (p * 100).roundToInt())
        },
        style = Ub.type.caption, color = Ub.colors.inkMuted,
    )
    Spacer(Modifier.height(Space.xs))
    ThinProgress(p ?: 0.5f)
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
        HiddenDataLine(vm, item)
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
        WorkingLine(item.kind == Kind.VIDEO, e)
        Row(verticalAlignment = Alignment.CenterVertically) {
            UbIconButton(R.drawable.ic_compare, stringResource(R.string.compare), vm::toggleMarkOverlay, toggled = !e.showMark)
            Spacer(Modifier.width(Space.s))
            PrimaryButton(stringResource(R.string.remove_mark), vm::removeMark, Modifier.weight(1f), enabled = !e.working)
        }
    } else {
        Text(stringResource(R.string.no_mark_found), style = Ub.type.bodyStrong, color = c.ink)
        Spacer(Modifier.height(Space.xs))
        Text(
            stringResource(if (item.kind == Kind.VIDEO) R.string.no_mark_body_video else R.string.no_mark_body),
            style = Ub.type.bodySm, color = c.inkMuted,
        )
        HiddenDataLine(vm, item)
        Spacer(Modifier.height(Space.m))
        PrimaryButton(stringResource(R.string.mark_by_hand), { vm.setMode(EditMode.BRUSH) }, Modifier.fillMaxWidth(), icon = R.drawable.ic_brush)
    }
}

@Composable
private fun BrushPanel(vm: MainViewModel, item: Item, e: EditorState) {
    val c = Ub.colors
    ModeSwitch(vm, item, e)
    Segmented(
        options = listOf(stringResource(R.string.tool_box), stringResource(R.string.tool_brush), stringResource(R.string.tool_eraser)),
        selected = e.tool.ordinal,
        onSelect = { vm.setTool(MarkTool.entries[it]) },
        enabled = MarkTool.entries.map { !e.working },
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(Space.m))
    val hint = stringResource(
        when (e.tool) {
            MarkTool.BOX -> R.string.box_hint
            MarkTool.BRUSH -> R.string.brush_hint
            MarkTool.ERASER -> R.string.eraser_hint
        },
    )
    Text(
        if (item.kind == Kind.VIDEO && e.tool != MarkTool.ERASER) {
            hint + " " + stringResource(if (e.follow) R.string.follow_hint else R.string.every_frame_hint)
        } else hint,
        style = Ub.type.bodySm, color = c.inkMuted,
    )
    Spacer(Modifier.height(Space.s))
    if (item.kind == Kind.VIDEO) VideoMarking(vm, item, e)
    if (e.tool != MarkTool.BOX) {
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
    }
    WorkingLine(item.kind == Kind.VIDEO, e)
    Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        SecondaryButton(stringResource(R.string.clear), vm::clearShapes, Modifier.weight(1f), enabled = e.shapes.isNotEmpty() && !e.working)
        PrimaryButton(stringResource(R.string.fill_marked_area), vm::fillMarked, Modifier.weight(1.4f), enabled = e.markedPixels > 0 && !e.working)
    }
}

/** Which frame to mark on, and whether the mark moves. */
@Composable
private fun VideoMarking(vm: MainViewModel, item: Item, e: EditorState) {
    val c = Ub.colors
    var time by remember(e.id, e.frameTimeUs) { mutableFloatStateOf(e.frameTimeUs.toFloat()) }
    val total = (item.durationMs * 1000f).coerceAtLeast(1f)
    val label = stringResource(R.string.frame_to_mark)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = Ub.type.label, color = c.ink, modifier = Modifier.weight(1f))
        Text(formatTenths(time), style = Ub.type.label, color = c.inkMuted)
    }
    Slider(
        value = time.coerceIn(0f, total), onValueChange = { time = it }, onValueChangeFinished = { vm.pickFrame(time.toLong()) },
        valueRange = 0f..total, enabled = !e.working,
        colors = SliderDefaults.colors(thumbColor = c.ink, activeTrackColor = c.ink, inactiveTrackColor = c.line),
        modifier = Modifier.semantics { contentDescription = label },
    )
    Row(
        Modifier.fillMaxWidth().toggleable(e.follow, enabled = !e.working, role = Role.Switch, onValueChange = vm::setFollow)
            .padding(vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.mark_moves), style = Ub.type.label, color = c.ink, modifier = Modifier.weight(1f))
        Switch(
            // The whole row is the control.
            checked = e.follow, onCheckedChange = null, enabled = !e.working,
            colors = SwitchDefaults.colors(
                checkedThumbColor = c.surface, checkedTrackColor = c.ink,
                uncheckedThumbColor = c.inkMuted, uncheckedTrackColor = c.surface, uncheckedBorderColor = c.inkMuted,
            ),
        )
    }
    Spacer(Modifier.height(Space.s))
}

/** Seconds with one decimal, since a mark can jump several times in a second or two. */
private fun formatTenths(timeUs: Float): String =
    String.format(java.util.Locale.getDefault(), "%.1f s", timeUs / 1_000_000f)

/** Where a followed mark was found: a bar per place it stayed at, with gaps where it was not seen. */
@Composable
private fun FollowedStrip(m: MovingArea, durationMs: Long) {
    val c = Ub.colors
    val stops = remember(m) { m.path.stops() }
    val total = (durationMs * 1000f).coerceAtLeast(1f)
    val percent = (m.path.coverage * 100).toInt()
    Text(
        if (stops.size == 1) stringResource(R.string.followed_one, percent) else stringResource(R.string.followed_places, percent, stops.size),
        style = Ub.type.caption, color = c.ink,
    )
    Spacer(Modifier.height(Space.xs))
    Canvas(Modifier.fillMaxWidth().height(8.dp)) {
        drawRect(c.line)
        val gap = 2.dp.toPx()
        for (s in stops) {
            val x0 = size.width * (s.startUs / total)
            val x1 = size.width * (s.endUs / total).coerceAtMost(1f)
            drawRect(c.restored, Offset(x0, 0f), Size(max(1f, x1 - x0 - gap), size.height))
        }
    }
    if (percent < 97) {
        Spacer(Modifier.height(Space.xs))
        Text(stringResource(R.string.followed_gaps), style = Ub.type.caption, color = c.inkMuted)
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
private fun ObjectPanel(vm: MainViewModel, item: Item, e: EditorState) {
    ModeSwitch(vm, item, e)
    val ready = e.objects.isNotEmpty() && e.tap == null && !e.working
    Text(
        stringResource(
            when {
                e.working -> R.string.working
                e.objects.isEmpty() -> R.string.object_hint
                else -> R.string.object_hint_more
            },
        ),
        style = Ub.type.bodySm, color = Ub.colors.inkMuted,
        // Room for the longest hint, so the photo does not move between taps.
        minLines = 2,
    )
    if (e.working) {
        Spacer(Modifier.height(Space.xs))
        ThinProgress(e.progress ?: 0f)
    }
    Spacer(Modifier.height(Space.s))
    SecondaryButton(
        stringResource(R.string.object_next_area), vm::nextArea, Modifier.fillMaxWidth(),
        enabled = ready && e.objects.last().hasOthers,
    )
    Spacer(Modifier.height(Space.s))
    Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        SecondaryButton(stringResource(R.string.clear), vm::clearObjects, Modifier.weight(1f), enabled = ready)
        PrimaryButton(
            pluralStringResource(R.plurals.erase_objects, max(1, e.objects.size)), vm::eraseObjects,
            Modifier.weight(1.4f), enabled = ready,
        )
    }
}

@Composable
private fun TextPanel(vm: MainViewModel, item: Item, e: EditorState) {
    val c = Ub.colors
    ModeSwitch(vm, item, e)
    when (val t = e.text) {
        null, is TextSearch.Running -> {
            val downloading = (t as? TextSearch.Running)?.downloading == true
            Text(
                stringResource(if (downloading) R.string.text_downloading else R.string.text_searching),
                style = Ub.type.bodySm, color = c.inkMuted,
            )
        }
        is TextSearch.Failed -> {
            Text(
                stringResource(if (t.notReady) R.string.text_not_ready else R.string.text_failed),
                style = Ub.type.bodySm, color = c.inkMuted,
            )
            Spacer(Modifier.height(Space.m))
            PrimaryButton(stringResource(R.string.retry), vm::findText, Modifier.fillMaxWidth())
        }
        is TextSearch.Found -> if (t.boxes.isEmpty()) {
            Text(stringResource(R.string.text_none), style = Ub.type.bodyStrong, color = c.ink)
            Spacer(Modifier.height(Space.xs))
            Text(stringResource(R.string.text_none_body), style = Ub.type.bodySm, color = c.inkMuted)
        } else {
            val all = t.selected.size == t.boxes.size
            Text(
                pluralStringResource(R.plurals.text_selected, t.boxes.size, t.selected.size, t.boxes.size),
                style = Ub.type.bodyStrong, color = c.ink,
            )
            Spacer(Modifier.height(Space.xs))
            Text(stringResource(R.string.text_hint), style = Ub.type.bodySm, color = c.inkMuted)
            if (e.working) {
                Spacer(Modifier.height(Space.s))
                ThinProgress(e.progress ?: 0f)
            }
            Spacer(Modifier.height(Space.m))
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                SecondaryButton(
                    stringResource(if (all) R.string.text_select_none else R.string.text_select_all),
                    { vm.selectAllText(!all) }, Modifier.weight(1f), enabled = !e.working,
                )
                PrimaryButton(
                    stringResource(if (e.working) R.string.working else R.string.text_remove), vm::removeText,
                    Modifier.weight(1.4f), enabled = t.selected.isNotEmpty() && !e.working,
                )
            }
        }
    }
}

@Composable
private fun ComparePanel(vm: MainViewModel, item: Item, e: EditorState) {
    val c = Ub.colors
    val cleaned = e.current?.cleaned ?: return
    // Keeps marking by hand in reach after a removal, to touch up what it left behind.
    ModeSwitch(vm, item, e)
    if (cleaned.faces.isNotEmpty()) {
        StatusLine(R.drawable.ic_face, pluralStringResource(R.plurals.faces_blurred, cleaned.faces.size, cleaned.faces.size), c.restored, strong = true)
        Spacer(Modifier.height(Space.xs))
        Text(stringResource(R.string.faces_blurred_body), style = Ub.type.bodySm, color = c.inkMuted)
        Spacer(Modifier.height(Space.s))
    }
    if (!cleaned.facesOnly) RemovalResult(item, cleaned)
    SourceWarning(item)
    HiddenDataLine(vm, item, removed = true)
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
    // Changing something else first must not leave the mark without a way to remove it.
    if (item.markLeft) {
        WorkingLine(item.kind == Kind.VIDEO, e)
        SecondaryButton(stringResource(R.string.remove_mark), vm::removeMark, Modifier.fillMaxWidth(), enabled = !e.working)
        Spacer(Modifier.height(Space.s))
    }
    if (item.kind == Kind.VIDEO) {
        val playing = e.view == EditView.PLAY
        SecondaryButton(
            stringResource(if (playing) R.string.back_to_compare else R.string.play_cleaned), vm::togglePlay,
            Modifier.fillMaxWidth(), icon = if (playing) R.drawable.ic_compare else R.drawable.ic_play,
        )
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
        cleaned.fix?.moving?.isNotEmpty() == true -> stringResource(R.string.removed_video_followed_body)
        cleaned.fix?.area != null -> stringResource(R.string.removed_video_marked_body)
        cleaned.fix?.mark?.learned == true -> stringResource(R.string.removed_video_learned_body)
        item.kind == Kind.VIDEO -> stringResource(R.string.removed_video_body)
        cleaned.method == Removal.Method.EXACT -> stringResource(R.string.removed_exactly_body, count(cleaned.changed))
        cleaned.method == Removal.Method.PARTLY_ESTIMATED -> stringResource(R.string.removed_partly_body, count(cleaned.filled), count(cleaned.changed))
        else -> stringResource(R.string.removed_estimated_body, count(cleaned.filled))
    }
    Text(body, style = Ub.type.bodySm, color = c.inkMuted)
    cleaned.fix?.moving?.forEach {
        Spacer(Modifier.height(Space.s))
        FollowedStrip(it, item.durationMs)
    }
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

