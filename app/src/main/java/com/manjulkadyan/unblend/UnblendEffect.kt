package com.manjulkadyan.unblend

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLUtils
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.manjulkadyan.unblend.core.AlphaUnblender
import com.manjulkadyan.unblend.core.OverlayMark

/**
 * Reverses the mark's blend on every video frame, on the GPU. The per-pixel blend
 * strength comes from the sparkle template or from the shape learned from the frames.
 */
@UnstableApi
class UnblendEffect(private val mark: OverlayMark) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        UnblendShaderProgram(mark, useHdr)
}

@UnstableApi
private class UnblendShaderProgram(
    private val m: OverlayMark,
    useHdr: Boolean,
) : BaseGlShaderProgram(/* useHighPrecisionColorComponents = */ useHdr, /* texturePoolCapacity = */ 1) {

    private val program: GlProgram = createProgram()
    private val alphaTex: Int = createAlphaTexture(m)
    private var frameW = 0
    private var frameH = 0

    private fun createProgram(): GlProgram = try {
        GlProgram(VERTEX, FRAGMENT).apply {
            setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
            )
        }
    } catch (e: GlUtil.GlException) {
        throw VideoFrameProcessingException(e)
    }

    /** Uploads the packed blend strengths as a small nearest-sampled texture. */
    private fun createAlphaTexture(m: OverlayMark): Int {
        val packed = AlphaUnblender.packAlpha(m.alpha)
        val bmp = Bitmap.createBitmap(packed, m.width, m.height, Bitmap.Config.ARGB_8888)
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        bmp.recycle()
        try {
            GlUtil.checkGlError()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
        return ids[0]
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        frameW = inputWidth
        frameH = inputHeight
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            program.setSamplerTexIdUniform("uAlphaSampler", alphaTex, 1)
            program.setFloatsUniform("uFrameSize", floatArrayOf(frameW.toFloat(), frameH.toFloat()))
            program.setFloatsUniform("uRect", floatArrayOf(m.x.toFloat(), m.y.toFloat(), m.width.toFloat(), m.height.toFloat()))
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        try {
            program.delete()
            GlUtil.deleteTexture(alphaTex)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    private companion object {
        const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vTexSamplingCoord;
void main() {
  gl_Position = aFramePosition;
  vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
}
"""

        // Frame textures have their origin at the bottom left, image rows count from
        // the top, so y is flipped before looking up the logo rectangle.
        const val FRAGMENT = """
precision highp float;
uniform sampler2D uTexSampler;
uniform sampler2D uAlphaSampler;
uniform vec2 uFrameSize;
uniform vec4 uRect;
varying vec2 vTexSamplingCoord;
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  vec2 px = vec2(vTexSamplingCoord.x * uFrameSize.x, (1.0 - vTexSamplingCoord.y) * uFrameSize.y);
  vec2 local = (px - uRect.xy) / uRect.zw;
  if (local.x >= 0.0 && local.y >= 0.0 && local.x < 1.0 && local.y < 1.0) {
    vec4 t = texture2D(uAlphaSampler, local);
    float a = (t.r * 255.0 + t.g) / 255.0;
    if (a > 0.0) {
      c.rgb = clamp((c.rgb - vec3(a)) / (1.0 - a), 0.0, 1.0);
    }
  }
  gl_FragColor = c;
}
"""
    }
}
