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
import com.manjulkadyan.unblend.core.EdgeFill
import com.manjulkadyan.unblend.core.MarkedArea
import kotlin.math.roundToInt

/** Where a marked area is on one frame, in whole pixels from where it was drawn. */
data class AreaOffset(val dx: Int, val dy: Int)

/**
 * Fills an area marked by hand from its surroundings on every frame, on the GPU. This is
 * [EdgeFill] as a shader.
 *
 * [offsetAt] gives the area's place on the frame at a presentation time in microseconds, or
 * null to leave that frame alone. By default the area stays where it was drawn.
 */
@UnstableApi
class MarkedAreaEffect(
    private val area: MarkedArea,
    private val offsetAt: (Long) -> AreaOffset? = { AreaOffset(0, 0) },
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        MarkedAreaShaderProgram(area, offsetAt, useHdr)
}

@UnstableApi
private class MarkedAreaShaderProgram(
    private val area: MarkedArea,
    private val offsetAt: (Long) -> AreaOffset?,
    useHdr: Boolean,
) : BaseGlShaderProgram(/* useHighPrecisionColorComponents = */ useHdr, /* texturePoolCapacity = */ 1) {

    private val program: GlProgram = try {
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
    private val distanceTex: Int = createDistanceTexture()
    private var frameW = 0
    private var frameH = 0

    /** Distances to the edge of the area in 1/16 px, split over the red and green channels. */
    private fun createDistanceTexture(): Int {
        val packed = area.distances().let { d ->
            IntArray(d.size) { i ->
                val v = (d[i] * 16f).roundToInt().coerceIn(0, 0xFFFF)
                (0xFF shl 24) or (v shl 8)
            }
        }
        val bmp = Bitmap.createBitmap(packed, area.region.width, area.region.height, Bitmap.Config.ARGB_8888)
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
        val r = area.region
        val at = offsetAt(presentationTimeUs)
        // An empty rectangle holds no pixel, so the frame passes through unchanged.
        val rect = if (at == null) FloatArray(4) else {
            floatArrayOf((r.x + at.dx).toFloat(), (r.y + at.dy).toFloat(), r.width.toFloat(), r.height.toFloat())
        }
        try {
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            program.setSamplerTexIdUniform("uDistanceSampler", distanceTex, 1)
            program.setFloatsUniform("uFrameSize", floatArrayOf(frameW.toFloat(), frameH.toFloat()))
            program.setFloatsUniform("uRect", rect)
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
            GlUtil.deleteTexture(distanceTex)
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

        // The same steps as EdgeFill.fill, in frame pixels with the origin at the top left.
        const val FRAGMENT = """
precision highp float;
uniform sampler2D uTexSampler;
uniform sampler2D uDistanceSampler;
uniform vec2 uFrameSize;
uniform vec4 uRect;
varying vec2 vTexSamplingCoord;
const float PI = 3.14159265;

float distanceAt(vec2 p) {
  vec2 local = floor(p) - uRect.xy;
  if (local.x < 0.0 || local.y < 0.0 || local.x >= uRect.z || local.y >= uRect.w) return 0.0;
  vec4 t = texture2D(uDistanceSampler, (local + 0.5) / uRect.zw);
  return floor(t.r * 255.0 + 0.5) * 16.0 + floor(t.g * 255.0 + 0.5) / 16.0;
}

void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  vec2 px = vec2(vTexSamplingCoord.x * uFrameSize.x, (1.0 - vTexSamplingCoord.y) * uFrameSize.y);
  px = floor(px) + 0.5;
  if (distanceAt(px) > 0.0) {
    vec3 sum = vec3(0.0);
    float total = 0.0;
    for (int k = 0; k < ${EdgeFill.RAYS}; k++) {
      float angle = 2.0 * PI * (float(k) + 0.5) / float(${EdgeFill.RAYS});
      vec2 u = vec2(cos(angle), sin(angle));
      float t = 0.0;
      bool hit = false;
      for (int s = 0; s < ${EdgeFill.MAX_STEPS}; s++) {
        float d = distanceAt(px + u * t);
        if (d <= 0.0) { hit = true; break; }
        t += max(d - 0.5, 1.0);
      }
      if (!hit) continue;
      float spread = t * PI / float(${EdgeFill.RAYS}) * 0.67;
      for (int j = -1; j <= 1; j++) {
        float out_ = t + (j == 0 ? 1.5 : 3.0);
        vec2 q = px + u * out_ + vec2(-u.y, u.x) * spread * float(j);
        if (q.x < 0.0 || q.y < 0.0 || q.x >= uFrameSize.x || q.y >= uFrameSize.y) continue;
        if (distanceAt(q) > 0.0) continue;
        q = (floor(q) + 0.5) / uFrameSize;
        sum += texture2D(uTexSampler, vec2(q.x, 1.0 - q.y)).rgb / t;
        total += 1.0 / t;
      }
    }
    if (total > 0.0) c.rgb = sum / total;
  }
  gl_FragColor = c;
}
"""
    }
}
