package com.sweep.app.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.BaseColumns
import android.provider.MediaStore

/** Everything that touches the phone's gallery goes through here. */
class MediaRepository(private val context: Context) {

    private val cr: ContentResolver get() = context.contentResolver
    private val imagesUri: Uri = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    private val videosUri: Uri = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)

    fun loadAll(): List<MediaItem> =
        (query(imagesUri, isVideo = false, trashed = false) + query(videosUri, isVideo = true, trashed = false))
            .sortedByDescending { it.date }

    fun loadTrashed(): List<MediaItem> =
        (query(imagesUri, isVideo = false, trashed = true) + query(videosUri, isVideo = true, trashed = true))
            .sortedBy { it.expiresAt }

    private fun query(collection: Uri, isVideo: Boolean, trashed: Boolean): List<MediaItem> {
        val projection = arrayOf(
            BaseColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.DATE_EXPIRES,
        )
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.MediaColumns.DATE_ADDED} DESC")
            if (trashed) putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
        }
        val out = ArrayList<MediaItem>()
        try {
            cr.query(collection, projection, args, null)?.use { c ->
                val iId = c.getColumnIndexOrThrow(BaseColumns._ID)
                val iName = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val iMime = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                val iSize = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val iTaken = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_TAKEN)
                val iAdded = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val iW = c.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH)
                val iH = c.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT)
                val iBucket = c.getColumnIndexOrThrow(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                val iRel = c.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
                val iDur = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DURATION)
                val iExp = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_EXPIRES)
                while (c.moveToNext()) {
                    val id = c.getLong(iId)
                    val name = c.getString(iName) ?: ""
                    val rel = c.getString(iRel) ?: ""
                    val bucket = c.getString(iBucket) ?: ""
                    val taken = if (c.isNull(iTaken)) 0L else c.getLong(iTaken)
                    val added = if (c.isNull(iAdded)) 0L else c.getLong(iAdded) * 1000L
                    out += MediaItem(
                        id = id,
                        uri = ContentUris.withAppendedId(collection, id),
                        isVideo = isVideo,
                        mime = c.getString(iMime) ?: "",
                        name = name,
                        bucket = bucket,
                        relPath = rel,
                        size = if (c.isNull(iSize)) 0L else c.getLong(iSize),
                        date = if (taken > 0L) taken else added,
                        width = if (c.isNull(iW)) 0 else c.getInt(iW),
                        height = if (c.isNull(iH)) 0 else c.getInt(iH),
                        durationMs = if (c.isNull(iDur)) 0L else c.getLong(iDur),
                        source = Source.classify(rel, bucket, name),
                        expiresAt = if (c.isNull(iExp)) 0L else c.getLong(iExp) * 1000L,
                        taken = taken > 0L,
                    )
                }
            }
        } catch (e: Exception) {
            // A storage volume can be unavailable (e.g. SD card removed); skip it.
        }
        return out
    }

    // ---- System requests. Each returns an IntentSender that shows Android's own
    // ---- confirmation (skipped automatically when "no-popup mode" is granted).

    fun trashRequest(uris: List<Uri>, trash: Boolean): IntentSender =
        MediaStore.createTrashRequest(cr, uris, trash).intentSender

    fun deleteRequest(uris: List<Uri>): IntentSender =
        MediaStore.createDeleteRequest(cr, uris).intentSender

    fun writeRequest(uris: List<Uri>): IntentSender =
        MediaStore.createWriteRequest(cr, uris).intentSender

    fun canManageMedia(): Boolean =
        Build.VERSION.SDK_INT >= 31 && MediaStore.canManageMedia(context)

    /** Moves a file into Pictures/<album>/ so it shows up as an album in any gallery app. */
    fun moveToAlbum(uri: Uri, album: String): Boolean = try {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/${cleanAlbum(album)}/")
        }
        cr.update(uri, values, null, null) > 0
    } catch (e: Exception) {
        false
    }

    companion object {
        fun cleanAlbum(name: String): String =
            name.replace("/", " ").replace("\\", " ").trim().ifBlank { "Sorted" }.take(40)
    }
}
