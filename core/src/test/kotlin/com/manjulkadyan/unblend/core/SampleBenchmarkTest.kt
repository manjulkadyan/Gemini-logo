package com.manjulkadyan.unblend.core

import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * Runs detection on real watermarked images when `UNBLEND_SAMPLES` points at a folder
 * of PNG/JPEG files. Skipped otherwise, so CI stays hermetic.
 */
class SampleBenchmarkTest {
    @Test
    fun reportDetectionsOnSamples() {
        val dir = System.getProperty("unblend.samples")?.let(::File) ?: return
        val eraser = WatermarkEraser()
        dir.listFiles { f -> f.extension.lowercase() in setOf("png", "jpg", "jpeg", "webp") }
            ?.sortedBy { it.name }
            ?.forEach { f ->
                val bi = ImageIO.read(f) ?: return@forEach
                val img = RgbImage(bi.width, bi.height, bi.getRGB(0, 0, bi.width, bi.height, null, 0, bi.width))
                val t0 = System.nanoTime()
                val d = eraser.detect(img)
                val r = d?.let { eraser.remove(img, it) }
                val ms = (System.nanoTime() - t0) / 1_000_000
                val line = if (d == null || r == null) "none" else
                    "size=${d.size} marginRight=${img.width - d.x - d.size} marginBottom=${img.height - d.y - d.size} " +
                        "score=${"%.2f".format(d.score)} ratio=${"%.2f".format(d.energyRatio)} gain=${"%.2f".format(d.gain)} " +
                        "${d.match} ${d.variant} ${r.method} changed=${r.changedPixels} filled=${r.filledPixels}"
                println("SAMPLE ${f.name} ${img.width}x${img.height} -> $line (${ms}ms)")
                System.getProperty("unblend.out")?.let { out ->
                    val o = java.awt.image.BufferedImage(img.width, img.height, java.awt.image.BufferedImage.TYPE_INT_RGB)
                    o.setRGB(0, 0, img.width, img.height, (r?.image ?: img).pixels, 0, img.width)
                    ImageIO.write(o, "png", File(out, f.nameWithoutExtension + "-clean.png"))
                }
            }
    }
}
