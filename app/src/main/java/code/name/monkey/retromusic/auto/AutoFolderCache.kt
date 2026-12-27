package code.name.monkey.retromusic.auto

import code.name.monkey.retromusic.model.Song
import code.name.monkey.retromusic.repository.SongRepository
import code.name.monkey.retromusic.util.FileUtil
import code.name.monkey.retromusic.util.PreferenceUtil
import java.io.File

object AutoFolderCache {

    data class FolderNode(
        val path: String,
        val name: String,
        val subFolders: List<FolderNode>,
        val songs: List<Song>
    )

    @Volatile
    private var folderMap: Map<String, FolderNode> = emptyMap()

    @Volatile
    private var lastSongCount: Int = -1

    fun ensureCache(songsRepository: SongRepository) {
        val allSongs = songsRepository.songs()
        // Si ya está construido y no ha cambiado el número de canciones, no hacemos nada
        if (folderMap.isNotEmpty() && allSongs.size == lastSongCount) return

        synchronized(this) {
            if (folderMap.isNotEmpty() && allSongs.size == lastSongCount) return
            buildTree(allSongs)
            lastSongCount = allSongs.size
        }
    }

    fun invalidate() {
        synchronized(this) {
            folderMap = emptyMap()
            lastSongCount = -1
        }
    }

    fun getFolder(path: String): FolderNode? = folderMap[path]

    private fun buildTree(allSongs: List<Song>) {
        val rootDir = FileUtil.safeGetCanonicalFile(PreferenceUtil.startDirectory)
        val rootPath = rootDir.canonicalPath

        val subFoldersMap = mutableMapOf<String, MutableSet<String>>()
        val songsMap = mutableMapOf<String, MutableList<Song>>()
        val allPaths = mutableSetOf<String>()

        allPaths.add(rootPath)

        for (song in allSongs) {
            val songFile = File(song.data)
            val parentDir = songFile.parentFile ?: continue
            val parentPath = try {
                parentDir.canonicalPath
            } catch (e: Exception) {
                parentDir.absolutePath
            }

            // Solo indexamos carpetas que cuelguen de startDirectory
            if (!parentPath.startsWith(rootPath)) continue

            songsMap.getOrPut(parentPath) { mutableListOf() }.add(song)
            allPaths.add(parentPath)

            // Subir por el árbol registrando carpetas intermedias hasta rootPath
            var currentPath = parentPath
            while (currentPath != rootPath && currentPath.length > rootPath.length) {
                val parent = File(currentPath).parent ?: break
                subFoldersMap.getOrPut(parent) { mutableSetOf() }.add(currentPath)
                allPaths.add(parent)
                currentPath = parent
            }
        }

        val builtMap = mutableMapOf<String, FolderNode>()

        fun buildNode(path: String): FolderNode {
            builtMap[path]?.let { return it }

            val children = subFoldersMap[path]
                ?.sortedBy { File(it).name.lowercase() }
                ?.map { buildNode(it) }
                ?: emptyList()

            val directSongs = songsMap[path]
                ?.sortedWith(compareBy({ it.trackNumber }, { it.title.lowercase() }))
                ?: emptyList()

            val node = FolderNode(
                path = path,
                name = File(path).name,
                subFolders = children,
                songs = directSongs
            )
            builtMap[path] = node
            return node
        }

        buildNode(rootPath)
        folderMap = builtMap
    }

    fun getSongsForFolder(
        songsRepository: SongRepository,
        path: String,
        recursive: Boolean = false
    ): List<Song> {
        ensureCache(songsRepository)
        val node = folderMap[path] ?: return emptyList()
        if (!recursive) return node.songs

        val result = mutableListOf<Song>()
        fun collect(current: FolderNode) {
            result.addAll(current.songs)
            current.subFolders.forEach { collect(it) }
        }
        collect(node)
        return result
    }

    fun getAllSongsRecursive(path: String): List<Song> {
        val node = folderMap[path] ?: return emptyList()
        if (node.subFolders.isEmpty()) return node.songs

        val result = mutableListOf<Song>()
        fun collect(current: FolderNode) {
            result.addAll(current.songs)
            current.subFolders.forEach { collect(it) }
        }
        collect(node)
        return result
    }
}
