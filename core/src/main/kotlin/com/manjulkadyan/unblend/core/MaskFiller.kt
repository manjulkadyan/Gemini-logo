package com.manjulkadyan.unblend.core

/**
 * Fills a masked area of an image. The brush, and any other tool that ends with "make these
 * pixels go away", builds a mask and passes it to a filler, so the way the area is filled can
 * change without touching the tools.
 */
fun interface MaskFiller {
    /**
     * Replaces, in place, every pixel of [image] whose entry in [mask] is true (one entry per
     * pixel, row by row). Pixels outside the mask are never changed.
     */
    fun fill(image: RgbImage, mask: BooleanArray)
}
