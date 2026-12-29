package com.sweep.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.sweep.app.analysis.Analyzer
import com.sweep.app.analysis.Embedder
import com.sweep.app.analysis.Face
import com.sweep.app.analysis.FaceReader
import com.sweep.app.analysis.Features
import com.sweep.app.analysis.Portrait
import com.sweep.app.analysis.Vec
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Local-only storage: your decisions, image analysis results and stats. */
class SweepDb(context: Context) : SQLiteOpenHelper(context, "sweep.db", null, 3) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE status(id INTEGER PRIMARY KEY, st INTEGER NOT NULL, ts INTEGER NOT NULL, size INTEGER NOT NULL DEFAULT 0, keys TEXT)")
        db.execSQL("CREATE TABLE fav(id INTEGER PRIMARY KEY)")
        db.execSQL("CREATE TABLE moves(id INTEGER PRIMARY KEY, album TEXT NOT NULL)")
        db.execSQL("CREATE TABLE feat(id INTEGER PRIMARY KEY, ver INTEGER, dhash INTEGER, sharp REAL, bright REAL, colorful REAL, texty REAL, faces INTEGER, emb BLOB)")
        db.execSQL("CREATE TABLE log(ts INTEGER NOT NULL, act INTEGER NOT NULL, bytes INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE kv(k TEXT PRIMARY KEY, v TEXT)")
        createVec(db)
        createPortrait(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createVec(db)
        if (oldVersion < 3) createPortrait(db)
    }

    private fun createVec(db: SQLiteDatabase) =
        db.execSQL("CREATE TABLE IF NOT EXISTS vec(id INTEGER PRIMARY KEY, ver INTEGER NOT NULL, v BLOB NOT NULL)")

    private fun createPortrait(db: SQLiteDatabase) =
        db.execSQL("CREATE TABLE IF NOT EXISTS portrait(id INTEGER PRIMARY KEY, ver INTEGER NOT NULL, date INTEGER NOT NULL, beauty REAL NOT NULL, faces BLOB)")

    class Row(val status: Status, val keys: List<String>)

    // ---- decisions

    fun loadStatus(): LinkedHashMap<Long, Row> {
        val out = LinkedHashMap<Long, Row>()
        readableDatabase.rawQuery("SELECT id, st, keys FROM status ORDER BY ts", null).use { c ->
            while (c.moveToNext()) {
                val st = Status.of(c.getInt(1)) ?: continue
                val keys = if (c.isNull(2)) emptyList() else c.getString(2).split(SEP).filter { it.isNotEmpty() }
                out[c.getLong(0)] = Row(st, keys)
            }
        }
        return out
    }

    fun setStatus(id: Long, st: Status?, size: Long, keys: List<String>) {
        val db = writableDatabase
        if (st == null) {
            db.delete("status", "id=?", arrayOf(id.toString()))
            return
        }
        val cv = ContentValues().apply {
            put("id", id)
            put("st", st.code)
            put("ts", System.currentTimeMillis())
            put("size", size)
            put("keys", keys.joinToString(SEP))
        }
        db.insertWithOnConflict("status", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun updateStatus(ids: Collection<Long>, st: Status) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cv = ContentValues().apply { put("st", st.code) }
            for (id in ids) db.update("status", cv, "id=?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Many decisions at once. Saved without traits on purpose: binning 300 photos of one event says
     * nothing about your taste, and must not teach Smart Sweep to push every camera photo.
     */
    fun setMany(rows: List<Triple<Long, Status?, Long>>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((id, st, size) in rows) setStatus(id, st, size, emptyList())
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---- favourites & album moves

    fun loadFavs(): Set<Long> {
        val out = HashSet<Long>()
        readableDatabase.rawQuery("SELECT id FROM fav", null).use { c ->
            while (c.moveToNext()) out += c.getLong(0)
        }
        return out
    }

    fun setFav(id: Long, on: Boolean) {
        val db = writableDatabase
        if (on) db.insertWithOnConflict("fav", null, ContentValues().apply { put("id", id) }, SQLiteDatabase.CONFLICT_IGNORE)
        else db.delete("fav", "id=?", arrayOf(id.toString()))
    }

    fun loadMoves(): Map<Long, String> {
        val out = HashMap<Long, String>()
        readableDatabase.rawQuery("SELECT id, album FROM moves", null).use { c ->
            while (c.moveToNext()) out[c.getLong(0)] = c.getString(1)
        }
        return out
    }

    fun setMove(id: Long, album: String?) {
        val db = writableDatabase
        if (album == null) db.delete("moves", "id=?", arrayOf(id.toString()))
        else db.insertWithOnConflict(
            "moves", null,
            ContentValues().apply { put("id", id); put("album", album) },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    // ---- image analysis cache

    fun loadFeatures(): HashMap<Long, Features> {
        val out = HashMap<Long, Features>()
        readableDatabase.rawQuery(
            "SELECT id, dhash, sharp, bright, colorful, texty, faces, emb FROM feat WHERE ver=?",
            arrayOf(Analyzer.VERSION.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out[c.getLong(0)] = Features(
                    dhash = c.getLong(1),
                    sharp = c.getFloat(2),
                    bright = c.getFloat(3),
                    colorful = c.getFloat(4),
                    texty = c.getFloat(5),
                    faces = c.getInt(6),
                    emb = fromBlob(if (c.isNull(7)) null else c.getBlob(7)),
                )
            }
        }
        return out
    }

    fun saveFeatures(list: List<Pair<Long, Features>>) {
        if (list.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((id, f) in list) {
                val cv = ContentValues().apply {
                    put("id", id)
                    put("ver", Analyzer.VERSION)
                    put("dhash", f.dhash)
                    put("sharp", f.sharp)
                    put("bright", f.bright)
                    put("colorful", f.colorful)
                    put("texty", f.texty)
                    put("faces", f.faces)
                    put("emb", toBlob(f.emb))
                }
                db.insertWithOnConflict("feat", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---- what each picture is of (used by "pull the rest")

    fun loadVecs(): HashMap<Long, Vec> {
        val out = HashMap<Long, Vec>()
        readableDatabase.rawQuery("SELECT id, v FROM vec WHERE ver=?", arrayOf(Embedder.VERSION.toString())).use { c ->
            while (c.moveToNext()) out[c.getLong(0)] = Vec(c.getBlob(1))
        }
        return out
    }

    fun saveVecs(list: List<Pair<Long, Vec>>) {
        if (list.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((id, v) in list) {
                val cv = ContentValues().apply {
                    put("id", id)
                    put("ver", Embedder.VERSION)
                    put("v", v.b)
                }
                db.insertWithOnConflict("vec", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---- the faces in each photo (used by "best of me"); numbers only, and only on this phone

    fun loadPortraits(): HashMap<Long, Portrait> {
        val out = HashMap<Long, Portrait>()
        readableDatabase.rawQuery("SELECT id, date, beauty, faces FROM portrait WHERE ver=?", arrayOf(FaceReader.VERSION.toString())).use { c ->
            while (c.moveToNext()) out[c.getLong(0)] = Portrait(c.getLong(0), c.getLong(1), c.getFloat(2), if (c.isNull(3)) emptyList() else unpackFaces(c.getBlob(3)))
        }
        return out
    }

    fun savePortraits(list: List<Portrait>) {
        if (list.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (p in list) {
                val cv = ContentValues().apply {
                    put("id", p.id)
                    put("ver", FaceReader.VERSION)
                    put("date", p.date)
                    put("beauty", p.beauty)
                    if (p.faces.isEmpty()) putNull("faces") else put("faces", packFaces(p.faces))
                }
                db.insertWithOnConflict("portrait", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun packFaces(l: List<Face>): ByteArray {
        val b = ByteBuffer.allocate(l.size * FACE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        for (f in l) {
            for (v in floatArrayOf(f.x, f.y, f.w, f.h, f.eyes, f.smile, f.turned, f.crisp, f.light)) b.putFloat(v)
            b.putInt(f.px)
            b.put(f.who)
        }
        return b.array()
    }

    private fun unpackFaces(a: ByteArray): List<Face> {
        val b = ByteBuffer.wrap(a).order(ByteOrder.LITTLE_ENDIAN)
        return List(a.size / FACE_BYTES) {
            Face(b.float, b.float, b.float, b.float, b.float, b.float, b.float, b.float, b.float, b.int, ByteArray(128).also { w -> b.get(w) })
        }
    }

    // ---- activity log (streaks) and small key/value store

    fun log(act: Int, bytes: Long) {
        writableDatabase.insert("log", null, ContentValues().apply {
            put("ts", System.currentTimeMillis())
            put("act", act)
            put("bytes", bytes)
        })
    }

    /** Distinct local dates (yyyy-MM-dd) with any swiping, newest first. */
    fun activeDays(): List<String> {
        val out = ArrayList<String>()
        readableDatabase.rawQuery(
            "SELECT DISTINCT date(ts/1000, 'unixepoch', 'localtime') AS d FROM log ORDER BY d DESC LIMIT 400",
            null,
        ).use { c ->
            while (c.moveToNext()) c.getString(0)?.let { out += it }
        }
        return out
    }

    fun getString(k: String): String? =
        readableDatabase.rawQuery("SELECT v FROM kv WHERE k=?", arrayOf(k)).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    fun putString(k: String, v: String) {
        writableDatabase.insertWithOnConflict(
            "kv", null,
            ContentValues().apply { put("k", k); put("v", v) },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun getLong(k: String): Long = getString(k)?.toLongOrNull() ?: 0L

    fun addLong(k: String, delta: Long) = putString(k, (getLong(k) + delta).toString())

    private fun toBlob(a: FloatArray): ByteArray {
        val bb = ByteBuffer.allocate(a.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in a) bb.putFloat(v)
        return bb.array()
    }

    private fun fromBlob(b: ByteArray?): FloatArray {
        if (b == null || b.size < 4) return FloatArray(Analyzer.EMB_SIZE)
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(b.size / 4) { bb.getFloat() }
    }

    companion object {
        private const val FACE_BYTES = 9 * 4 + 4 + 128
        const val SEP = "\u001F"
    }
}
