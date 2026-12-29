package com.sweep.app.analysis

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.util.Log
import com.sweep.app.data.MediaItem
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Looks at one photo with four small models that ship inside the app, all offline:
 *   faces.tflite  finds faces (YuNet, MIT)
 *   who.tflite    turns a face into 128 numbers that are alike for one person (MobileFaceNet, Apache 2.0)
 *   mesh.tflite   468 points on a face, for eyes and smile (MediaPipe, Apache 2.0)
 *   taste.tflite  how good the picture is, learned from photo contests (NIMA by idealo, Apache 2.0)
 * Not thread-safe: use one instance from one thread at a time.
 */
class FaceReader(context: Context) : Closeable {
    private val finder = load(context, "faces.tflite")
    private val who = load(context, "who.tflite")
    private val mesh = load(context, "mesh.tflite")
    private val taste = load(context, "taste.tflite")

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val square = Bitmap.createBitmap(FaceMath.DET, FaceMath.DET, Bitmap.Config.ARGB_8888)
    private val face112 = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888)
    private val face192 = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
    private val whole = Bitmap.createBitmap(224, 224, Bitmap.Config.ARGB_8888)
    // one per picture size: the interpreter wants a buffer that is exactly as big as the model's input
    private val inputs = listOf(FaceMath.DET, 112, 192, 224).associate { it * it to ByteBuffer.allocateDirect(it * it * 3 * 4).order(ByteOrder.nativeOrder()) }
    private var input = inputs.getValue(112 * 112)
    private val px = IntArray(FaceMath.DET * FaceMath.DET)

    /** The finder's outputs by name, whatever order the file keeps them in. */
    private val outs: Map<String, Pair<Int, FloatBuffer>> = (0 until finder.outputTensorCount).associate { i ->
        val t = finder.getOutputTensor(i)
        val name = Regex("(cls|obj|bbox|kps)_(8|16|32)").find(t.name())?.value ?: error("unexpected output ${t.name()}")
        name to (i to floats(t.numElements()))
    }
    private val meshPoints = (0 until mesh.outputTensorCount).first { mesh.getOutputTensor(it).numElements() == 468 * 3 }

    /** Null when the photo can't be opened. A photo without faces comes back with an empty list. */
    fun read(cr: ContentResolver, item: MediaItem): Portrait? {
        val bmp = try {
            // the photo itself, not Android's thumbnail: asking for thumbnails this big would fill the phone with copies
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(cr, item.uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val k = 1280f / max(info.size.width, info.size.height)
                if (k < 1f) d.setTargetSize(max(1, (info.size.width * k).roundToInt()), max(1, (info.size.height * k).roundToInt()))
            }
        } catch (e: Throwable) {
            return null
        }
        return try {
            val real = max(item.width, item.height).let { if (it > 0) it.toFloat() / max(bmp.width, bmp.height) else 1f }
            val found = find(bmp).filter { it.w >= 24 }.sortedByDescending { it.w * it.h }.take(8)
            val faces = found.map { one(bmp, it, real) }
            Portrait(item.id, item.date, if (faces.isEmpty()) 0f else beauty(bmp), faces)
        } catch (e: Throwable) {
            Log.w("Sweep", "reading faces in ${item.id}", e)
            null
        } finally {
            bmp.recycle()
        }
    }

    private fun find(bmp: Bitmap): List<FaceMath.Found> {
        val k = FaceMath.DET.toFloat() / max(bmp.width, bmp.height)
        Canvas(square).apply {
            drawColor(Color.BLACK)
            drawBitmap(bmp, Matrix().apply { setScale(k, k) }, paint)
        }
        fill(square) { c -> input.putFloat((c and 0xFF).toFloat()); input.putFloat(((c shr 8) and 0xFF).toFloat()); input.putFloat(((c shr 16) and 0xFF).toFloat()) }
        val map = HashMap<Int, Any>()
        for ((_, o) in outs) { o.second.rewind(); map[o.first] = o.second }
        finder.runForMultipleInputsOutputs(arrayOf<Any>(input), map)
        fun get(n: String) = listOf("8", "16", "32").map { s -> outs.getValue("${n}_$s").second.let { b -> b.rewind(); FloatArray(b.capacity()).also { b.get(it) } } }
        return FaceMath.decode(get("cls"), get("obj"), get("bbox"), get("kps"), k)
    }

    private fun one(bmp: Bitmap, f: FaceMath.Found, real: Float): Face {
        // turned and zoomed so the eyes, nose and mouth sit where the matching model expects them
        val a = FaceMath.align(f.pts)
        draw(bmp, face112, Matrix().apply { setValues(floatArrayOf(a[0], -a[1], a[2], a[1], a[0], a[3], 0f, 0f, 1f)) })
        fill(face112) { c -> input.putFloat((((c shr 16) and 0xFF) - 127.5f) / 128f); input.putFloat((((c shr 8) and 0xFF) - 127.5f) / 128f); input.putFloat(((c and 0xFF) - 127.5f) / 128f) }
        val id = Array(1) { FloatArray(128) }
        who.run(input, id)
        val grey = FloatArray(80 * 88)
        for (y in 0 until 88) for (x in 0 until 80) {
            val c = px[(y + 16) * 112 + x + 16]
            grey[y * 80 + x] = 0.299f * ((c shr 16) and 0xFF) + 0.587f * ((c shr 8) and 0xFF) + 0.114f * (c and 0xFF)
        }

        val roll = atan2(f.pts[3] - f.pts[1], f.pts[2] - f.pts[0])
        val z = 192f / (max(f.w, f.h) * 1.5f)
        val ca = cos(roll) * z
        val sa = sin(roll) * z
        val cx = f.x + f.w / 2
        val cy = f.y + f.h / 2
        draw(bmp, face192, Matrix().apply { setValues(floatArrayOf(ca, sa, 96f - ca * cx - sa * cy, -sa, ca, 96f + sa * cx - ca * cy, 0f, 0f, 1f)) })
        fill(face192) { c -> input.putFloat(((c shr 16) and 0xFF) / 255f); input.putFloat(((c shr 8) and 0xFF) / 255f); input.putFloat((c and 0xFF) / 255f) }
        val res = HashMap<Int, Any>()
        for (i in 0 until mesh.outputTensorCount) res[i] = floats(mesh.getOutputTensor(i).numElements())
        mesh.runForMultipleInputsOutputs(arrayOf<Any>(input), res)
        val pts = (res.getValue(meshPoints) as FloatBuffer).let { b -> b.rewind(); FloatArray(b.capacity()).also { b.get(it) } }
        val look = FaceMath.look(pts)

        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        return Face(f.x / w, f.y / h, f.w / w, f.h / h, look.eyes, look.smile, look.turned, FaceMath.crisp(grey, 80, 88), grey.average().toFloat(), (f.w * real).roundToInt(), Vec.pack(id[0]).b)
    }

    private fun beauty(bmp: Bitmap): Float {
        draw(bmp, whole, Matrix().apply { setScale(224f / bmp.width, 224f / bmp.height) })
        fill(whole) { c -> input.putFloat(((c shr 16) and 0xFF) / 127.5f - 1f); input.putFloat(((c shr 8) and 0xFF) / 127.5f - 1f); input.putFloat((c and 0xFF) / 127.5f - 1f) }
        val p = Array(1) { FloatArray(10) }
        taste.run(input, p)
        var s = 0f
        for (i in 0 until 10) s += (i + 1) * p[0][i]
        return s
    }

    private fun draw(from: Bitmap, to: Bitmap, m: Matrix) = Canvas(to).run {
        drawColor(Color.BLACK)
        drawBitmap(from, m, paint)
    }

    /** Puts the pixels of [b] into [input], ready to run; they stay in [px] too. */
    private inline fun fill(b: Bitmap, put: (Int) -> Unit) {
        val n = b.width * b.height
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        input = inputs.getValue(n)
        input.clear()
        for (i in 0 until n) put(px[i])
        input.rewind()
    }

    override fun close() {
        finder.close(); who.close(); mesh.close(); taste.close()
    }

    companion object {
        const val VERSION = 1

        private fun floats(n: Int): FloatBuffer = ByteBuffer.allocateDirect(4 * n).order(ByteOrder.nativeOrder()).asFloatBuffer()

        private fun load(ctx: Context, name: String): Interpreter {
            val bytes = ctx.assets.open(name).use { it.readBytes() }
            val model = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
            model.put(bytes)
            model.rewind()
            return Interpreter(model, Interpreter.Options().setNumThreads(2)).also { it.allocateTensors() }
        }
    }
}
