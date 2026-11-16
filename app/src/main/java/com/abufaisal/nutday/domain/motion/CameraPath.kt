package com.abufaisal.nutday.domain.motion

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A translation in normalized frame units (1.0 == one full frame width). */
data class CameraOffset(val dx: Float = 0f, val dy: Float = 0f) {
    operator fun minus(other: CameraOffset): CameraOffset =
        CameraOffset(dx - other.dx, dy - other.dy)

    val isZero: Boolean get() = dx == 0f && dy == 0f

    companion object {
        val ZERO = CameraOffset()
    }
}

/**
 * Cumulative camera translation for a recording, one sample per analyzed frame.
 *
 * Offsets are normalized to the square frame so they stay resolution independent and can be fed
 * straight into the 1080-unit overlay design space.
 *
 * `offsets[2*i]` is the horizontal offset at frame `i`, `offsets[2*i + 1]` the vertical one.
 * Offsets start at zero and describe how far the *scene* has travelled since the first frame, so an
 * overlay anchored at time T sits at `base + offset(t) - offset(T)`.
 */
class CameraPath private constructor(
    /** Analyzed frames per second; equals the decoded frame rate of the clip. */
    val frameRateHz: Float,
    private val offsets: FloatArray,
) {
    val frameCount: Int get() = offsets.size / 2

    val isEmpty: Boolean get() = frameCount == 0

    fun offsetAtFrame(index: Int): CameraOffset {
        if (frameCount == 0) return CameraOffset.ZERO
        val clamped = index.coerceIn(0, frameCount - 1)
        return CameraOffset(offsets[clamped * 2], offsets[clamped * 2 + 1])
    }

    /** Linear interpolation between samples; times outside the clip clamp to the ends. */
    fun offsetAtMs(timeMs: Long): CameraOffset {
        if (frameCount == 0) return CameraOffset.ZERO
        if (frameCount == 1) return offsetAtFrame(0)
        val fps = if (frameRateHz > 0.01f) frameRateHz else 30f
        val position = (timeMs.coerceAtLeast(0L) / 1000f) * fps
        val lower = position.toInt()
        if (lower >= frameCount - 1) return offsetAtFrame(frameCount - 1)
        val fraction = position - lower
        val a = offsetAtFrame(lower)
        val b = offsetAtFrame(lower + 1)
        return CameraOffset(
            dx = a.dx + (b.dx - a.dx) * fraction,
            dy = a.dy + (b.dy - a.dy) * fraction,
        )
    }

    /**
     * Displacement of the scene between [anchorMs] and [timeMs]; this is what an overlay anchored at
     * [anchorMs] must add to its authored position.
     */
    fun displacement(anchorMs: Long, timeMs: Long): CameraOffset =
        offsetAtMs(timeMs) - offsetAtMs(anchorMs)

    fun toByteArray(): ByteArray {
        val buffer = ByteBuffer.allocate(HEADER_BYTES + frameCount * 2 * 4)
            .order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(MAGIC)
        buffer.putShort(VERSION.toShort())
        buffer.putShort(0)
        buffer.putFloat(frameRateHz)
        buffer.putInt(frameCount)
        for (value in offsets) buffer.putFloat(value)
        return buffer.array()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CameraPath) return false
        return frameRateHz == other.frameRateHz && offsets.contentEquals(other.offsets)
    }

    override fun hashCode(): Int = 31 * frameRateHz.hashCode() + offsets.contentHashCode()

    override fun toString(): String = "CameraPath(frames=$frameCount, fps=$frameRateHz)"

    companion object {
        private const val MAGIC = 0x4E444350 // "NDCP"
        private const val VERSION = 1
        private const val HEADER_BYTES = 4 + 2 + 2 + 4 + 4

        fun fromOffsets(frameRateHz: Float, offsets: FloatArray): CameraPath =
            CameraPath(frameRateHz, offsets.copyOf())

        fun fromByteArray(bytes: ByteArray?): CameraPath? {
            if (bytes == null || bytes.size < HEADER_BYTES) return null
            return try {
                val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                if (buffer.int != MAGIC) return null
                val version = buffer.short.toInt()
                if (version != VERSION) return null
                buffer.short // reserved
                val fps = buffer.float
                val count = buffer.int
                if (count < 0 || count > MAX_FRAMES) return null
                if (bytes.size < HEADER_BYTES + count * 2 * 4) return null
                val offsets = FloatArray(count * 2)
                for (i in offsets.indices) offsets[i] = buffer.float
                CameraPath(fps, offsets)
            } catch (_: Exception) {
                null
            }
        }

        /** 60 s at 60 fps, a hard guard against corrupt or hostile blobs. */
        const val MAX_FRAMES = 3_600
    }
}
