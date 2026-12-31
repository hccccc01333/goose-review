package com.gooseassist.data

import java.io.File

/** Persistent match artifacts. Logical evidence paths stay compatible with old event JSON. */
internal class UserDataFiles(private val files: File) {
    private val root = File(files, ROOT)
    val routes = File(root, "routes")
    val meetings = File(root, "meeting_sessions")
    val archives = File(root, "archives")

    fun routeDirectory(gameId: Long) =
        locations(routes).firstOrNull { File(it, "game_$gameId.json").isFile } ?: routes

    fun image(path: String, writing: Boolean = false): File? {
        if (path.contains("..") || path.contains('\\')) return null
        val current = when {
            path.startsWith("evidence/") -> File(root, path)
            !writing && path.startsWith("debug_sessions/") -> File(files, path)
            else -> return null
        }
        val selected = if (writing || current.isFile) current else File(files, path)
        val base = files.canonicalFile
        return selected.canonicalFile.takeIf { it.path.startsWith(base.path + File.separator) }
    }

    companion object {
        private const val ROOT = "user_data"

        /** New files win on name collisions. Standalone fixture directories stay isolated. */
        fun locations(directory: File): List<File> {
            val root = directory.parentFile ?: return listOf(directory)
            val files = root.parentFile ?: return listOf(directory)
            return if (root.name == ROOT) listOf(directory, File(files, directory.name)) else listOf(directory)
        }
    }
}
