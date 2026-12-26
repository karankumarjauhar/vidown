package `in`.karan.vdl.core

import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import `in`.karan.vdl.model.SavedFile
import java.io.File
import java.util.Locale

object MediaStoreHelper {

    private const val APP_FOLDER = "VideoDownloader"

    fun saveToPublicStorage(
        context: Context,
        source: File,
        isAudio: Boolean,
        prefs: PrefsManager,
        customBaseName: String? = null
    ): SavedFile {
        val ext = source.extension.lowercase(Locale.ROOT).ifEmpty { if (isAudio) "mp3" else "mp4" }
        val baseName = UrlUtils.sanitizeFilename(customBaseName ?: source.nameWithoutExtension)
        val displayName = "$baseName.$ext"
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: if (isAudio) "audio/mpeg" else "video/mp4"

        val useMusic = isAudio && prefs.saveAudioToMusicFolder
        val collection = if (useMusic) {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Downloads.EXTERNAL_CONTENT_URI
        }
        val relativePath = if (useMusic) {
            "${Environment.DIRECTORY_MUSIC}/$APP_FOLDER"
        } else {
            "${Environment.DIRECTORY_DOWNLOADS}/$APP_FOLDER"
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val resolver = context.contentResolver
        val uri = resolver.insert(collection, values)
            ?: error("File save nahi hui (MediaStore error)")

        try {
            resolver.openOutputStream(uri)?.use { out ->
                source.inputStream().use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            } ?: error("Output stream khul nahi paaya")

            val doneValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(uri, doneValues, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }

        return SavedFile(
            uri = uri,
            displayName = displayName,
            mimeType = mime,
            sizeBytes = source.length(),
            dateAddedSec = System.currentTimeMillis() / 1000L,
            isAudio = isAudio,
            relativePath = relativePath
        )
    }

    fun listSavedFiles(context: Context): List<SavedFile> {
        val result = mutableListOf<SavedFile>()
        result += queryCollection(
            context = context,
            collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            folderPrefix = "${Environment.DIRECTORY_DOWNLOADS}/$APP_FOLDER"
        )
        result += queryCollection(
            context = context,
            collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            folderPrefix = "${Environment.DIRECTORY_MUSIC}/$APP_FOLDER"
        )
        return result.distinctBy { it.uri }.sortedByDescending { it.dateAddedSec }
    }

    private fun queryCollection(
        context: Context,
        collection: Uri,
        folderPrefix: String
    ): List<SavedFile> {
        val items = mutableListOf<SavedFile>()
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.RELATIVE_PATH
        )
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        val selectionArgs = arrayOf("%$folderPrefix%")
        val sortOrder = "${MediaStore.MediaColumns.DATE_ADDED} DESC"

        runCatching {
            context.contentResolver.query(collection, projection, selection, selectionArgs, sortOrder)?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val mimeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                val sizeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val dateCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val pathCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)

                while (c.moveToNext()) {
                    val id = c.getLong(idCol)
                    val name = c.getString(nameCol) ?: continue
                    val size = c.getLong(sizeCol)
                    if (size <= 0L) continue
                    val mimeRaw = c.getString(mimeCol) ?: ""
                    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    val mime = mimeRaw.ifEmpty {
                        MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
                    }
                    val isAudio = mime.startsWith("audio/") || ext in setOf("mp3", "m4a", "aac", "opus", "ogg", "wav", "flac")
                    val uri = ContentUris.withAppendedId(collection, id)
                    items += SavedFile(
                        uri = uri,
                        displayName = name,
                        mimeType = mime,
                        sizeBytes = size,
                        dateAddedSec = c.getLong(dateCol),
                        isAudio = isAudio,
                        relativePath = c.getString(pathCol) ?: folderPrefix
                    )
                }
            }
        }
        return items
    }

    fun deleteFile(context: Context, file: SavedFile): Boolean {
        return runCatching {
            context.contentResolver.delete(file.uri, null, null) > 0
        }.getOrDefault(false)
    }

    fun openFile(context: Context, file: SavedFile): Boolean {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(file.uri, file.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(Intent.createChooser(intent, "Play / Open with").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    fun shareFile(context: Context, file: SavedFile): Boolean {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = file.mimeType
            putExtra(Intent.EXTRA_STREAM, file.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return try {
            context.startActivity(Intent.createChooser(intent, "Share file").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    fun getDisplayName(context: Context, uri: Uri): String {
        var name = "media_file"
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.takeIf { it.isNotBlank() }?.let { name = it }
                }
            }
        }
        return name
    }

    fun getFileSize(context: Context, uri: Uri): Long {
        var size = 0L
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) size = c.getLong(0)
            }
        }
        return size
    }

    fun getDurationMs(context: Context, uri: Uri): Long {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(context, uri)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Throwable) {
            0L
        } finally {
            runCatching { mmr.release() }
        }
    }

    fun copyUriToTempFile(context: Context, uri: Uri, destDir: File, fileName: String): File {
        destDir.mkdirs()
        val outFile = File(destDir, fileName)
        context.contentResolver.openInputStream(uri)?.use { input ->
            outFile.outputStream().use { out ->
                input.copyTo(out, bufferSize = 64 * 1024)
            }
        } ?: error("Selected file padhi nahi ja saki")
        return outFile
    }
}
