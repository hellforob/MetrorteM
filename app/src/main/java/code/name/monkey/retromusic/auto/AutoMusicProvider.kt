/*
 * Copyright (c) 2019 Hemanth Savarala.
 *
 * Licensed under the GNU General Public License v3
 *
 * This is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by
 *  the Free Software Foundation either version 3 of the License, or (at your option) any later version.
 *
 * This software is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 */
package code.name.monkey.retromusic.auto

import android.content.Context
import android.content.res.Resources
import android.support.v4.media.MediaBrowserCompat
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.helper.MusicPlayerRemote
import code.name.monkey.retromusic.model.CategoryInfo
import code.name.monkey.retromusic.model.Song
import code.name.monkey.retromusic.repository.*
import code.name.monkey.retromusic.service.MusicService
import code.name.monkey.retromusic.util.MusicUtil
import code.name.monkey.retromusic.util.PreferenceUtil
import java.lang.ref.WeakReference
import code.name.monkey.retromusic.fragments.folder.FoldersFragment
import code.name.monkey.retromusic.util.FileUtil
import java.io.File
import java.io.FileFilter
import code.name.monkey.retromusic.auto.AutoFolderCache

/**
 * Created by Beesham Sarendranauth (Beesham)
 */
class AutoMusicProvider(
    private val mContext: Context,
    private val songsRepository: SongRepository,
    private val albumsRepository: AlbumRepository,
    private val artistsRepository: ArtistRepository,
    private val genresRepository: GenreRepository,
    private val playlistsRepository: PlaylistRepository,
    private val topPlayedRepository: TopPlayedRepository
) {
    private var mMusicService: WeakReference<MusicService>? = null

    fun setMusicService(service: MusicService) {
        mMusicService = WeakReference(service)
    }

    fun getChildren(mediaId: String?, resources: Resources): List<MediaBrowserCompat.MediaItem> {
        val mediaItems: MutableList<MediaBrowserCompat.MediaItem> = ArrayList()
        when (mediaId) {
            AutoMediaIDHelper.MEDIA_ID_ROOT -> {
                mediaItems.addAll(getRootChildren(resources))
            }
            AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_PLAYLIST -> for (playlist in playlistsRepository.playlists()) {
                mediaItems.add(
                    AutoMediaItem.with(mContext)
                        .path(AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_PLAYLIST, playlist.id)
                        .icon(R.drawable.ic_playlist_play)
                        .title(playlist.name)
                        .subTitle(playlist.getInfoString(mContext))
                        .asPlayable()
                        .build()
                )
            }
            AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_ALBUM -> for (album in albumsRepository.albums()) {
                mediaItems.add(
                    AutoMediaItem.with(mContext)
                        .path(mediaId, album.id)
                        .title(album.title)
                        .subTitle(album.albumArtist ?: album.artistName)
                        .icon(MusicUtil.getMediaStoreAlbumCoverUri(album.id))
                        .asPlayable()
                        .build()
                )
            }
            AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_ARTIST -> for (artist in artistsRepository.artists()) {
                mediaItems.add(
                    AutoMediaItem.with(mContext)
                        .asPlayable()
                        .path(mediaId, artist.id)
                        .title(artist.name)
                        .build()
                )
            }
            AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_ALBUM_ARTIST -> for (artist in artistsRepository.albumArtists()) {
                mediaItems.add(
                    AutoMediaItem.with(mContext)
                        .asPlayable()
                        // we just pass album id here as we don't have album artist id's
                        .path(mediaId, artist.safeGetFirstAlbum().id)
                        .title(artist.name)
                        .build()
                )
            }
            AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_GENRE -> for (genre in genresRepository.genres()) {
                mediaItems.add(
                    AutoMediaItem.with(mContext)
                        .asPlayable()
                        .path(mediaId, genre.id)
                        .title(genre.name)
                        .build()
                )
            }
            AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_QUEUE ->
                mMusicService?.get()?.playingQueue
                    ?.let {
                        for (song in it) {
                            mediaItems.add(
                                AutoMediaItem.with(mContext)
                                    .asPlayable()
                                    .path(mediaId, song.id)
                                    .title(song.title)
                                    .subTitle(song.artistName)
                                    .icon(MusicUtil.getMediaStoreAlbumCoverUri(song.albumId))
                                    .build()
                            )
                        }
                    }
            AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_FOLDER -> {
                val rootDir = FileUtil.safeGetCanonicalFile(PreferenceUtil.startDirectory)
                mediaItems.add(
                    AutoMediaItem.with(mContext)
                        .asPlayable()
                        .path("PLAY_ALL_FOLDER_" + rootDir.absolutePath)
                        .icon(R.drawable.ic_play_arrow)
                        .title("Play all")
                        .build()
                )
                addFolderChildren(rootDir, mediaItems)
            }
            else -> {
                if (mediaId != null && mediaId.startsWith("FOLDER_ALPHA_")) {
                    // Formato: FOLDER_ALPHA_<bucketKey>|<canonicalPath>
                    val payload = mediaId.removePrefix("FOLDER_ALPHA_")
                    val separatorIndex = payload.indexOf('|')
                    if (separatorIndex != -1) {
                        val bucketKey = payload.substring(0, separatorIndex)
                        val folderPath = payload.substring(separatorIndex + 1)
                        addAlphaBucketChildren(folderPath, bucketKey, mediaItems)
                    }
                } else if (mediaId != null && mediaId.startsWith(AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_FOLDER)) {
                    val folderPath = mediaId.removePrefix(AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_FOLDER + "_")
                    val dir = FileUtil.safeGetCanonicalFile(File(folderPath))
                    mediaItems.add(
                        AutoMediaItem.with(mContext)
                            .asPlayable()
                            .path("PLAY_ALL_FOLDER_" + dir.canonicalPath)
                            .icon(R.drawable.ic_play_arrow)
                            .title("Play all")
                            .build()
                    )
                    addFolderChildren(dir, mediaItems)
                } else {
                    getPlaylistChildren(mediaId, mediaItems)
                }
            }
        }
        return mediaItems
    }

    private fun getPlaylistChildren(
        mediaId: String?,
        mediaItems: MutableList<MediaBrowserCompat.MediaItem>
    ) {
        val songs = when (mediaId) {
            AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_TOP_TRACKS -> {
                topPlayedRepository.topTracks()
            }
            AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_HISTORY -> {
                topPlayedRepository.recentlyPlayedTracks()
            }
            AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_SUGGESTIONS -> {
                topPlayedRepository.notRecentlyPlayedTracks().take(8)
            }
            else -> {
                emptyList()
            }
        }
        songs.forEach { song ->
            mediaItems.add(
                getPlayableSong(mediaId, song)
            )
        }
    }

    private fun getRootChildren(resources: Resources): List<MediaBrowserCompat.MediaItem> {
        val mediaItems: MutableList<MediaBrowserCompat.MediaItem> = ArrayList()
        val libraryCategories = PreferenceUtil.libraryCategory
        libraryCategories.forEach {
            if (it.visible) {
                when (it.category) {
                    CategoryInfo.Category.Albums -> {
                        mediaItems.add(
                            AutoMediaItem.with(mContext)
                                .asBrowsable()
                                .path(AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_ALBUM)
                                .gridLayout(true)
                                .icon(R.drawable.ic_album)
                                .title(resources.getString(R.string.albums)).build()
                        )
                    }
                    CategoryInfo.Category.Artists -> {
                        if (PreferenceUtil.albumArtistsOnly) {
                            mediaItems.add(
                                AutoMediaItem.with(mContext)
                                    .asBrowsable()
                                    .path(AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_ALBUM_ARTIST)
                                    .icon(R.drawable.ic_album_artist)
                                    .title(resources.getString(R.string.album_artist)).build()
                            )
                        } else {
                            mediaItems.add(
                                AutoMediaItem.with(mContext)
                                    .asBrowsable()
                                    .path(AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_ARTIST)
                                    .icon(R.drawable.ic_artist)
                                    .title(resources.getString(R.string.artists)).build()
                            )
                        }
                    }
                    CategoryInfo.Category.Genres -> {
                        mediaItems.add(
                            AutoMediaItem.with(mContext)
                                .asBrowsable()
                                .path(AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_GENRE)
                                .icon(R.drawable.ic_guitar)
                                .title(resources.getString(R.string.genres)).build()
                        )
                    }
                    CategoryInfo.Category.Playlists -> {
                        mediaItems.add(
                            AutoMediaItem.with(mContext)
                                .asBrowsable()
                                .path(AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_PLAYLIST)
                                .icon(R.drawable.ic_playlist_play)
                                .title(resources.getString(R.string.playlists)).build()
                        )
                    }
                    CategoryInfo.Category.Folder -> {
                        mediaItems.add(
                            AutoMediaItem.with(mContext)
                                .asBrowsable()
                                .path(AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_FOLDER)
                                .icon(R.drawable.ic_folder)
                                .title(resources.getString(R.string.folders)).build()
                        )
                    }

                    else -> {
                    }
                }
            }
        }
        mediaItems.add(
            AutoMediaItem.with(mContext)
                .asPlayable()
                .path(AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_SHUFFLE)
                .icon(R.drawable.ic_shuffle)
                .title(resources.getString(R.string.action_shuffle_all))
                .subTitle(MusicUtil.getPlaylistInfoString(mContext, songsRepository.songs()))
                .build()
        )
        mediaItems.add(
            AutoMediaItem.with(mContext)
                .asBrowsable()
                .path(AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_QUEUE)
                .icon(R.drawable.ic_queue_music)
                .title(resources.getString(R.string.queue))
                .subTitle(MusicUtil.getPlaylistInfoString(mContext, MusicPlayerRemote.playingQueue))
                .asBrowsable().build()
        )
        mediaItems.add(
            AutoMediaItem.with(mContext)
                .asBrowsable()
                .path(AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_TOP_TRACKS)
                .icon(R.drawable.ic_trending_up)
                .title(resources.getString(R.string.my_top_tracks))
                .subTitle(
                    MusicUtil.getPlaylistInfoString(
                        mContext,
                        topPlayedRepository.topTracks()
                    )
                )
                .asBrowsable().build()
        )
        mediaItems.add(
            AutoMediaItem.with(mContext)
                .asBrowsable()
                .path(AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_SUGGESTIONS)
                .icon(R.drawable.ic_face)
                .title(resources.getString(R.string.suggestion_songs))
                .subTitle(
                    MusicUtil.getPlaylistInfoString(
                        mContext,
                        topPlayedRepository.notRecentlyPlayedTracks().takeIf {
                            it.size > 9
                        } ?: emptyList()
                    )
                )
                .asBrowsable().build()
        )
        mediaItems.add(
            AutoMediaItem.with(mContext)
                .asBrowsable()
                .path(AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_HISTORY)
                .icon(R.drawable.ic_history)
                .title(resources.getString(R.string.history))
                .subTitle(
                    MusicUtil.getPlaylistInfoString(
                        mContext,
                        topPlayedRepository.recentlyPlayedTracks()
                    )
                )
                .asBrowsable().build()
        )
        return mediaItems
    }

    private fun getPlayableSong(mediaId: String?, song: Song): MediaBrowserCompat.MediaItem {
        return AutoMediaItem.with(mContext)
            .asPlayable()
            .path(mediaId, song.id)
            .title(song.title)
            .subTitle(song.artistName)
            .icon(MusicUtil.getMediaStoreAlbumCoverUri(song.albumId))
            .build()
    }

    companion object {
        private const val ALPHA_GROUP_THRESHOLD = 60
    }

    private fun addFolderChildren(
        directory: File,
        mediaItems: MutableList<MediaBrowserCompat.MediaItem>
    ) {
        AutoFolderCache.ensureCache(songsRepository)

        val canonicalPath = try {
            directory.canonicalPath
        } catch (e: Exception) {
            directory.absolutePath
        }

        val folderNode = AutoFolderCache.getFolder(canonicalPath) ?: return
        val currentFolderMediaId = "${AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_FOLDER}_$canonicalPath"

        // 1. Subcarpetas reales
        for (subFolder in folderNode.subFolders) {
            val isAlphaGrid = subFolder.songs.size > ALPHA_GROUP_THRESHOLD
            val allSubFolderSongs = AutoFolderCache.getAllSongsRecursive(subFolder.path)
            mediaItems.add(
                AutoMediaItem.with(mContext)
                    .asBrowsable()
                    .gridLayout(isAlphaGrid)
                    .path("${AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_FOLDER}_${subFolder.path}")
                    .icon(R.drawable.ic_folder)
                    .title(subFolder.name)
                    .subTitle(MusicUtil.getPlaylistInfoString(mContext, allSubFolderSongs))
                    .build()
            )
        }

        // 2. Si hay pocas canciones, mostrarlas directamente
        if (folderNode.songs.size <= ALPHA_GROUP_THRESHOLD) {
            for (song in folderNode.songs) {
                mediaItems.add(getPlayableSong(currentFolderMediaId, song))
            }
            return
        }

        // 3. Si hay muchas canciones (>60), agrupar alfabéticamente por título en cuadrículs
        val grouped = groupSongsAlphabetically(folderNode.songs)
        for ((bucketLabel, bucketSongs) in grouped) {
            mediaItems.add(
                AutoMediaItem.with(mContext)
                    .asBrowsable()
                    .path("FOLDER_ALPHA_${bucketLabel}|$canonicalPath")
                    .icon(getLetterIconBitmap(bucketLabel))
                    .title(bucketLabel)
                    .subTitle(MusicUtil.getPlaylistInfoString(mContext, bucketSongs))
                    .build()
            )
        }
    }

    private fun addAlphaBucketChildren(
        canonicalPath: String,
        bucketLabel: String,
        mediaItems: MutableList<MediaBrowserCompat.MediaItem>
    ) {
        AutoFolderCache.ensureCache(songsRepository)
        val folderNode = AutoFolderCache.getFolder(canonicalPath) ?: return
        val currentFolderMediaId = "${AutoMediaIDHelper.MEDIA_ID_MUSICS_BY_FOLDER}_$canonicalPath"

        val bucketSongs = groupSongsAlphabetically(folderNode.songs)[bucketLabel] ?: return
        for (song in bucketSongs) {
            mediaItems.add(getPlayableSong(currentFolderMediaId, song))
        }
    }

    private fun groupSongsAlphabetically(songs: List<Song>): LinkedHashMap<String, List<Song>> {
        // Ordenamos alfabéticamente por título para que los grupos A-Z tengan sentido
        val sorted = songs.sortedBy { normalizeInitial(it.title) + it.title.lowercase() }

        // Si hay más de 250 canciones, usamos letras individuales (A, B, C...); si no, bloques de 3 letras (A–C, D–F...)
        val useSingleLetters = sorted.size > 250

        val result = LinkedHashMap<String, MutableList<Song>>()
        for (song in sorted) {
            val label = getBucketLabel(song.title, useSingleLetters)
            result.getOrPut(label) { mutableListOf() }.add(song)
        }
        return LinkedHashMap(result)
    }

    private fun normalizeInitial(text: String): Char {
        val clean = java.text.Normalizer.normalize(text.trim(), java.text.Normalizer.Form.NFD)
            .replace("\\p{InCombiningDiacriticalMarks}+".toRegex(), "")
            .uppercase()
        val first = clean.firstOrNull { it.isLetterOrDigit() } ?: '#'
        return if (first.isDigit()) '#' else first
    }

    private fun getBucketLabel(title: String, singleLetter: Boolean): String {
        val ch = normalizeInitial(title)
        if (ch == '#' || ch !in 'A'..'Z') return "#"
        if (singleLetter) return ch.toString()

        return when (ch) {
            in 'A'..'C' -> "A – C"
            in 'D'..'F' -> "D – F"
            in 'G'..'I' -> "G – I"
            in 'J'..'L' -> "J – L"
            in 'M'..'O' -> "M – O"
            in 'P'..'R' -> "P – R"
            in 'S'..'U' -> "S – U"
            else -> "V – Z"
        }
    }

    private val letterBitmapCache = mutableMapOf<String, android.graphics.Bitmap>()

    private fun getLetterIconBitmap(label: String): android.graphics.Bitmap {
        letterBitmapCache[label]?.let { return it }

        val size = 256
        val bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)

        // Fondo oscuro redondeado de alto contraste
        val bgPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#242933")
            style = android.graphics.Paint.Style.FILL
        }
        val rect = android.graphics.RectF(8f, 8f, size - 8f, size - 8f)
        canvas.drawRoundRect(rect, 36f, 36f, bgPaint)

        // Borde sutil para separar bien cada botón en la cuadrícula
        val borderPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#4A5568")
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = 4f
        }
        canvas.drawRoundRect(rect, 36f, 36f, borderPaint)

        // Texto centrado
        val textPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
            textSize = if (label.length > 2) 76f else 128f
        }

        val xPos = size / 2f
        val yPos = (size / 2f) - ((textPaint.descent() + textPaint.ascent()) / 2f)
        canvas.drawText(label, xPos, yPos, textPaint)

        letterBitmapCache[label] = bitmap
        return bitmap
    }
}