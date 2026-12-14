package com.manjulkadyan.unblend.ui

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.dp

/**
 * The Unblend mark in its two colours, on the 48 grid from the logo board: a radius 18 circle
 * split by a 1.5 line, the right half as 4 px squares on a 6 px pitch. The colours come from
 * [Ub.colors], so the mark follows the in-app theme choice and not only the system dark mode.
 * It is decorative: the app name next to it carries the meaning.
 */
@Composable
fun UnblendMark(modifier: Modifier = Modifier) {
    val c = Ub.colors
    val mark = remember(c.logoDisc, c.logoSquares, c.logoLine) {
        ImageVector.Builder(
            name = "UnblendMark", defaultWidth = 24.dp, defaultHeight = 24.dp,
            viewportWidth = 48f, viewportHeight = 48f,
        )
            .addPath(PathParser().parsePathString(DISC).toNodes(), fill = SolidColor(c.logoDisc))
            .addPath(PathParser().parsePathString(SQUARES).toNodes(), fill = SolidColor(c.logoSquares))
            .addPath(PathParser().parsePathString(LINE).toNodes(), fill = SolidColor(c.logoLine))
            .build()
    }
    Image(rememberVectorPainter(mark), contentDescription = null, modifier = modifier)
}

private const val DISC = "M22,6.11 A18,18 0 0,0 22,41.89 Z"
private const val SQUARES = "M26,7h4v4h-4z M26,13h4v4h-4z M26,19h4v4h-4z M26,25h4v4h-4z M26,31h4v4h-4z " +
    "M26,37h4v4h-4z M32,13h4v4h-4z M32,19h4v4h-4z M32,25h4v4h-4z M32,31h4v4h-4z M38,19h4v4h-4z M38,25h4v4h-4z"
private const val LINE = "M23.25,1h1.5v46h-1.5z"
