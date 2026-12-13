package com.manjulkadyan.unmark.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.manjulkadyan.unmark.Editor
import com.manjulkadyan.unmark.Item
import com.manjulkadyan.unmark.Status
import kotlin.math.max
import kotlin.math.min

@Composable
fun EditorScreen(
    editor: Editor,
    item: Item?,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onErase: (List<List<Pair<Float, Float>>>, Float) -> Unit,
    onAuto: () -> Unit,
    onUndo: () -> Unit,
    onSave: () -> Unit,
) {
    var brushMode by remember(editor.itemId) { mutableStateOf(item?.status == Status.NotFound) }
    var split by remember(editor.itemId) { mutableFloatStateOf(0.5f) }
    val imgW = editor.result.width
    val imgH = editor.result.height
    var radius by remember(editor.itemId) { mutableFloatStateOf(max(6f, min(imgW, imgH) / 60f)) }
    val strokes = remember(editor.itemId) { mutableStateListOf<List<Offset>>() }
    var current by remember { mutableStateOf<List<Offset>>(emptyList()) }

    Scaffold(
        topBar = { EditorTopBar(item?.name ?: "Image", onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (editor.busy) LinearProgressIndicator(Modifier.fillMaxWidth())

            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(8.dp)) {
                val density = LocalDensity.current
                val boxW = with(density) { maxWidth.toPx() }
                val boxH = with(density) { maxHeight.toPx() }
                // Geometry of the image inside the box with ContentScale.Fit.
                val scale = min(boxW / imgW, boxH / imgH)
                val left = (boxW - imgW * scale) / 2f
                val top = (boxH - imgH * scale) / 2f
                fun toImage(o: Offset) = Offset((o.x - left) / scale, (o.y - top) / scale)
                fun toScreen(o: Offset) = Offset(o.x * scale + left, o.y * scale + top)

                Image(
                    bitmap = editor.result.asImageBitmap(),
                    contentDescription = "Cleaned image",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
                if (!brushMode) {
                    // Before image, revealed left of the split line.
                    Image(
                        bitmap = editor.original.asImageBitmap(),
                        contentDescription = "Original image",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().drawWithContent {
                            clipRect(right = size.width * split) { this@drawWithContent.drawContent() }
                        },
                    )
                    Canvas(Modifier.fillMaxSize()) {
                        val x = size.width * split
                        drawLine(Color.White, Offset(x, top), Offset(x, top + imgH * scale), strokeWidth = 3f)
                    }
                    Text(
                        "Before",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                    )
                    Text(
                        "After",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                    )
                } else {
                    Canvas(
                        Modifier.fillMaxSize().pointerInput(editor.itemId, scale, left, top) {
                            detectDragGestures(
                                onDragStart = { current = listOf(toImage(it)) },
                                onDrag = { change, _ -> current = current + toImage(change.position) },
                                onDragEnd = {
                                    if (current.isNotEmpty()) strokes.add(current)
                                    current = emptyList()
                                },
                                onDragCancel = { current = emptyList() },
                            )
                        },
                    ) {
                        val paint = Color(0x99FF4D6D)
                        for (s in strokes + listOf(current)) {
                            if (s.isEmpty()) continue
                            val path = Path().apply {
                                val first = toScreen(s.first())
                                moveTo(first.x, first.y)
                                // A lone tap still draws a dot.
                                lineTo(first.x + 0.1f, first.y)
                                s.drop(1).forEach { p -> toScreen(p).let { lineTo(it.x, it.y) } }
                            }
                            drawPath(
                                path, paint,
                                style = Stroke(width = radius * 2 * scale, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                        }
                    }
                }
            }

            if (brushMode) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Brush", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(56.dp))
                    Slider(
                        value = radius,
                        onValueChange = { radius = it },
                        valueRange = 3f..max(12f, min(imgW, imgH) / 12f),
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Compare", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(72.dp))
                    Slider(value = split, onValueChange = { split = it }, modifier = Modifier.weight(1f))
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = brushMode,
                    onClick = { brushMode = !brushMode; strokes.clear() },
                    label = { Text("Brush") },
                )
                if (brushMode) {
                    OutlinedButton(onClick = { strokes.clear() }, enabled = strokes.isNotEmpty()) { Text("Clear") }
                    Box(Modifier.weight(1f))
                    Button(
                        onClick = {
                            onErase(strokes.map { s -> s.map { it.x to it.y } }, radius)
                            strokes.clear()
                        },
                        enabled = strokes.isNotEmpty() && !editor.busy,
                    ) { Text("Erase") }
                } else {
                    OutlinedButton(onClick = onAuto, enabled = !editor.busy) { Text("Auto") }
                    OutlinedButton(onClick = onUndo, enabled = editor.history.isNotEmpty() && !editor.busy) { Text("Undo") }
                    Box(Modifier.weight(1f))
                    Button(onClick = onSave, enabled = !editor.busy) { Text(if (item?.saved == true) "Saved" else "Save") }
                }
            }
        }
    }
}
