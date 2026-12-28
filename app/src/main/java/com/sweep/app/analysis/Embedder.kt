package com.sweep.app.analysis

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.util.Size
import com.sweep.app.data.MediaItem
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Runs the small image model that ships inside the app (assets/looks.tflite: Google's
 * MobileNet V3 Small embedder, Apache 2.0). Works offline; pictures never leave the phone.
 * Not thread-safe: use one instance from one thread at a time.
 */
class Embedder(context: Context) : Closeable {

    private val net: Interpreter
    private val input = ByteBuffer.allocateDirect(SIDE * SIDE * 3 * 4).order(ByteOrder.nativeOrder())
    private val out = Array(1) { FloatArray(DIM) }
    private val px = IntArray(SIDE * SIDE)

    init {
        val bytes = context.assets.open("looks.tflite").use { it.readBytes() }
        val model = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        model.put(bytes)
        model.rewind()
        net = Interpreter(model, Interpreter.Options().setNumThreads(2))
    }

    fun embed(cr: ContentResolver, item: MediaItem): Vec? {
        val raw = try {
            cr.loadThumbnail(item.uri, Size(256, 256), null)
        } catch (e: Throwable) {
            return null
        }
        var soft: Bitmap? = null
        var sq: Bitmap? = null
        return try {
            soft = if (raw.config == Bitmap.Config.ARGB_8888) raw else raw.copy(Bitmap.Config.ARGB_8888, false)
            if (soft == null) return null
            sq = Bitmap.createScaledBitmap(soft, SIDE, SIDE, true)
            sq.getPixels(px, 0, SIDE, 0, 0, SIDE, SIDE)
            input.rewind()
            for (c in px) {
                input.putFloat(((c shr 16) and 0xFF) / 255f)
                input.putFloat(((c shr 8) and 0xFF) / 255f)
                input.putFloat((c and 0xFF) / 255f)
            }
            input.rewind()
            net.run(input, out)
            Vec.pack(out[0])
        } catch (e: Throwable) {
            null
        } finally {
            if (sq != null && sq !== soft && sq !== raw) sq.recycle()
            if (soft != null && soft !== raw) soft.recycle()
            raw.recycle()
        }
    }

    override fun close() = net.close()

    companion object {
        const val VERSION = 1
        const val SIDE = 224
        const val DIM = 1024
    }
}
