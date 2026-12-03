package com.example.data.local

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.example.core.common.DiagnosticLogger
import com.example.core.database.PlaylistDao
import com.example.core.database.PlaylistEntity
import com.example.core.database.PlaylistTrackCrossRef
import com.example.core.database.RecentPartyDao
import com.example.core.database.RecentPartyEntity
import com.example.core.database.TrackDao
import com.example.core.database.TrackEntity
import com.example.core.model.Playlist
import com.example.core.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

class MusicLibraryRepository(
    private val context: Context,
    private val trackDao: TrackDao,
    private val playlistDao: PlaylistDao,
    private val recentPartyDao: RecentPartyDao
) {
    val allTracks: Flow<List<Track>> =
        trackDao.observeAllTracks().map { list -> list.map { it.toModel() } }

    val recentTracks: Flow<List<Track>> =
        trackDao.observeRecentTracks().map { list -> list.map { it.toModel() } }

    val playlists: Flow<List<Playlist>> =
        playlistDao.observePlaylists().map { list -> list.map { it.toModel() } }

    val recentParties: Flow<List<RecentPartyEntity>> =
        recentPartyDao.observeRecentParties()

    fun observePlaylistTracks(playlistId: Long): Flow<List<Track>> =
        playlistDao.observeTracksForPlaylist(playlistId).map { list -> list.map { it.toModel() } }

    suspend fun importDocumentUris(uris: List<Uri>): Int = withContext(Dispatchers.IO) {
        var importedCount = 0
        val entities = mutableListOf<TrackEntity>()
        for (uri in uris) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val entity = extractTrackFromUri(uri)
            if (entity != null) {
                entities.add(entity)
                importedCount++
            }
        }
        if (entities.isNotEmpty()) {
            trackDao.upsertTracks(entities)
            DiagnosticLogger.info("MusicLibrary", "Imported $importedCount audio file(s) via SAF.")
        }
        importedCount
    }

    suspend fun scanDeviceMediaStore(): Int = withContext(Dispatchers.IO) {
        val entities = mutableListOf<TrackEntity>()
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.SIZE
        )
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        val sortOrder = "${MediaStore.Audio.Media.TITLE} ASC"

        runCatching {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                null,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)

                while (cursor.moveToNext()) {
                    val mediaId = cursor.getLong(idCol)
                    val duration = cursor.getLong(durationCol)
                    if (duration < 1000L) continue
                    val contentUri = ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        mediaId
                    )
                    val albumId = cursor.getLong(albumIdCol)
                    val albumArtUri = ContentUris.withAppendedId(
                        Uri.parse("content://media/external/audio/albumart"),
                        albumId
                    ).toString()

                    entities.add(
                        TrackEntity(
                            id = stableId(contentUri.toString()),
                            title = cursor.getString(titleCol)?.takeIf { it.isNotBlank() } ?: "Unknown Track",
                            artist = cursor.getString(artistCol)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "Unknown Artist",
                            album = cursor.getString(albumCol)?.takeIf { it.isNotBlank() } ?: "Local Audio",
                            durationMs = duration,
                            uriString = contentUri.toString(),
                            mimeType = cursor.getString(mimeCol) ?: "audio/mpeg",
                            sizeBytes = cursor.getLong(sizeCol),
                            artworkUri = albumArtUri,
                            addedAtMs = System.currentTimeMillis()
                        )
                    )
                }
            }
        }.onFailure {
            DiagnosticLogger.warn("MusicLibrary", "MediaStore scan skipped: ${it.message}")
        }

        if (entities.isNotEmpty()) {
            trackDao.upsertTracks(entities)
            DiagnosticLogger.info("MusicLibrary", "Indexed ${entities.size} MediaStore tracks.")
        }
        entities.size
    }

    private fun extractTrackFromUri(uri: Uri): TrackEntity? {
        return try {
            var displayName = "Local Audio"
            var sizeBytes = 0L
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIndex >= 0) {
                        displayName = cursor.getString(nameIndex) ?: displayName
                    }
                    if (sizeIndex >= 0) {
                        sizeBytes = cursor.getLong(sizeIndex)
                    }
                }
            }

            val retriever = MediaMetadataRetriever()
            var title = displayName.substringBeforeLast('.')
            var artist = "Local Artist"
            var album = "Imported Audio"
            var durationMs = 0L
            var artworkPath: String? = null

            try {
                retriever.setDataSource(context, uri)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.takeIf { it.isNotBlank() }?.let { title = it }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.takeIf { it.isNotBlank() }?.let { artist = it }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                    ?.takeIf { it.isNotBlank() }?.let { album = it }
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L

                val embeddedArt = retriever.embeddedPicture
                if (embeddedArt != null && embeddedArt.isNotEmpty()) {
                    val artDir = File(context.cacheDir, "artwork").apply { mkdirs() }
                    val artFile = File(artDir, "${stableId(uri.toString())}.jpg")
                    artFile.writeBytes(embeddedArt)
                    artworkPath = Uri.fromFile(artFile).toString()
                }
            } catch (_: Exception) {
                // Keep displayName fallback metadata if retriever fails on uncommon container
            } finally {
                runCatching { retriever.release() }
            }

            val mime = context.contentResolver.getType(uri) ?: guessMimeFromName(displayName)
            TrackEntity(
                id = stableId(uri.toString()),
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                uriString = uri.toString(),
                mimeType = mime,
                sizeBytes = sizeBytes,
                artworkUri = artworkPath,
                addedAtMs = System.currentTimeMillis()
            )
        } catch (e: Exception) {
            DiagnosticLogger.error("MusicLibrary", "Failed to read audio URI: ${e.message}")
            null
        }
    }

    suspend fun markTrackPlayed(trackId: String) = trackDao.markPlayed(trackId)

    suspend fun removeTrack(trackId: String) = trackDao.deleteTrack(trackId)

    suspend fun createPlaylist(name: String, description: String = ""): Long {
        val clean = name.trim()
        require(clean.isNotEmpty())
        return playlistDao.insertPlaylist(
            PlaylistEntity(name = clean, description = description.trim())
        )
    }

    suspend fun deletePlaylist(playlistId: Long) {
        playlistDao.clearPlaylistTracks(playlistId)
        playlistDao.deletePlaylist(playlistId)
    }

    suspend fun addTrackToPlaylist(playlistId: Long, trackId: String) {
        val nextPos = playlistDao.nextPosition(playlistId)
        playlistDao.addTrackToPlaylist(
            PlaylistTrackCrossRef(playlistId = playlistId, trackId = trackId, position = nextPos)
        )
    }

    suspend fun removeTrackFromPlaylist(playlistId: Long, trackId: String) {
        playlistDao.removeTrackFromPlaylist(playlistId, trackId)
    }

    suspend fun saveRecentParty(roomCode: String, roomName: String, hostIp: String, role: String) {
        recentPartyDao.saveRecentParty(
            RecentPartyEntity(
                roomCode = roomCode,
                roomName = roomName,
                hostIp = hostIp,
                role = role
            )
        )
    }

    suspend fun clearLocalCache(): Long = withContext(Dispatchers.IO) {
        val cacheDir = context.cacheDir
        val freed = calculateDirSize(cacheDir)
        cacheDir.listFiles()?.forEach { file ->
            runCatching { file.deleteRecursively() }
        }
        DiagnosticLogger.info("Storage", "Cleared local cache (${freed / 1024} KB freed).")
        freed
    }

    suspend fun getLocalCacheSizeBytes(): Long = withContext(Dispatchers.IO) {
        calculateDirSize(context.cacheDir)
    }

    private fun calculateDirSize(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        return dir.listFiles()?.sumOf { calculateDirSize(it) } ?: 0L
    }

    private fun stableId(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return bytes.take(8).joinToString("") { "%02x".format(it) }
    }

    private fun guessMimeFromName(name: String): String {
        return when (name.substringAfterLast('.', "").lowercase()) {
            "mp3" -> "audio/mpeg"
            "m4a", "aac" -> "audio/mp4"
            "wav" -> "audio/wav"
            "ogg", "opus" -> "audio/ogg"
            "flac" -> "audio/flac"
            else -> "audio/mpeg"
        }
    }
}
