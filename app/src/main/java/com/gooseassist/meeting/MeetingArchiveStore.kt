package com.gooseassist.meeting

import com.gooseassist.data.UserDataFiles

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONObject

/**
 * Durable sidecar files for structured meeting observations.
 *
 * One snapshot per game + meeting. The latest complete snapshot replaces the previous
 * one atomically; raw frames/events remain untouched in their original stores. This is
 * intentionally independent of the Room event journal so experimental meeting fields
 * never change how existing timeline/AI screens interpret OBSERVE/MANUAL_NOTE events.
 */
class MeetingArchiveStore(private val directory: File) {
    private val locations = UserDataFiles.locations(directory)
    private fun snapshots(gameId: Long) = locations.flatMap { dir ->
        File(dir, "game_$gameId").listFiles().orEmpty().filter { it.isFile }
    }.distinctBy { it.name }

    @Synchronized
    fun save(gameId: Long, meetingIndex: Int, snapshot: JSONObject, nowMs: Long = System.currentTimeMillis()): File {
        require(gameId > 0) { "gameId must be positive" }
        require(meetingIndex in 1..99) { "meetingIndex must be 1..99" }
        val gameDirectory = File(directory, "game_$gameId")
        if (!gameDirectory.exists() && !gameDirectory.mkdirs()) {
            error("cannot create meeting archive directory: ${gameDirectory.path}")
        }
        val target = File(gameDirectory, "meeting_$meetingIndex.json")
        val payload = JSONObject(snapshot.toString())
            .put("gameId", gameId)
            .put("meetingIndex", meetingIndex)
            .put("savedAt", nowMs)
        val temporary = File(gameDirectory, ".meeting_${meetingIndex}_${System.nanoTime()}.tmp")
        try {
            temporary.writeText(payload.toString(2))
            try {
                Files.move(
                    temporary.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: Exception) {
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            return target
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }

    @Synchronized
    fun load(gameId: Long): List<JSONObject> {
        require(gameId > 0) { "gameId must be positive" }
        return snapshots(gameId)
            .mapNotNull { file ->
                val index = indexOf(file.name) ?: return@mapNotNull null
                val json = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return@mapNotNull null
                index to json
            }
            .sortedBy { it.first }
            .map { it.second }
    }

    @Synchronized
    fun load(gameId: Long, meetingIndex: Int): JSONObject? {
        require(gameId > 0) { "gameId must be positive" }
        if (meetingIndex !in 1..99) return null
        val file = snapshots(gameId).firstOrNull { it.name == "meeting_$meetingIndex.json" } ?: return null
        return runCatching { JSONObject(file.readText()) }.getOrNull()
    }

    @Synchronized
    fun gameIds(): List<Long> = locations.flatMap { it.listFiles().orEmpty().toList() }
        .mapNotNull { file ->
            if (!file.isDirectory) return@mapNotNull null
            Regex("game_([1-9][0-9]*)").let { pattern ->
                pattern.matchEntire(file.name)?.groupValues?.getOrNull(1)?.toLongOrNull()
            }
        }
        .distinct().sorted()

    private fun indexOf(name: String): Int? = Regex("meeting_([1-9][0-9]*)\\.json").matchEntire(name)
        ?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..99 }
}
