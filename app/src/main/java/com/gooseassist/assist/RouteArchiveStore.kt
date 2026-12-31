package com.gooseassist.assist

import com.gooseassist.data.UserDataFiles

import java.io.File
import org.json.JSONObject
import kotlin.math.abs

data class RouteArchiveGame(val id: Long,val startedAt: Long)
data class StoredRoute(val gameId: Long,val mapId: String,val points: List<RoutePoint>,val skippedLines: Int=0,val reviewNote: String?=null,val projectionScale: ProjectionScale?=null,
    val sightings: List<SeatSighting> = emptyList(),val recovered: Map<Long,SpatialEvidence> = emptyMap())

/** Associates durable route files with real games. Existing files are retained and linked by their start anchor. */
class RouteArchiveStore(private val directory: File,
    private val geometry: (String)->RouteGeometry?=MapAreaMasks::geometry) {
    private val locations = UserDataFiles.locations(directory)
    private fun source(gameId: Long) = locations.firstOrNull { File(it,"game_$gameId.json").isFile } ?: directory

    @Synchronized fun register(gameId: Long,fileName: String,startedAt: Long,method: String="direct",mapId: String=GameMaps.SHIP) {
        require(gameId>0 && validName(fileName))
        directory.mkdirs()
        File(directory,"game_$gameId.json").writeText(JSONObject().put("gameId",gameId).put("file",fileName)
            .put("mapId",mapId).put("startedAt",startedAt).put("linkMethod",method).toString())
    }
    @Synchronized fun gameIds(): Set<Long> = locations.flatMap { it.listFiles().orEmpty().toList() }.mapNotNull {file ->
        Regex("game_(\\d+)\\.json").matchEntire(file.name)?.groupValues?.get(1)?.toLongOrNull()
    }.toSet()
    private var previousLinks:Pair<List<RouteArchiveGame>,List<Long>>?=null
    @Synchronized fun linkLegacy(games: List<RouteArchiveGame>) {
        val stamp=games to locations.map { it.lastModified() }
        if(previousLinks==stamp)return
        val linked=gameIds().toMutableSet()
        for (dir in locations) linkUnclaimed(dir, games, linked)
        previousLinks=stamp
    }
    private fun linkUnclaimed(dir: File, games: List<RouteArchiveGame>, linked: MutableSet<Long>) {
        val claimed=dir.listFiles().orEmpty().filter {it.name.startsWith("game_")}.flatMap {
            runCatching {val row=JSONObject(it.readText());listOfNotNull(row.optString("file").takeIf(::validName),row.optString("recoveredRouteFile").takeIf(::validName))}.getOrDefault(emptyList())
        }.toSet()
        dir.listFiles().orEmpty().filter {validName(it.name) && it.name !in claimed}.forEach {file ->
            val first=runCatching {file.useLines {lines -> lines.firstOrNull()?.let {decode(JSONObject(it))}}}.getOrNull() ?: return@forEach
            val anchor=first.wallClock-first.offsetMs
            val candidates=games.filter {it.id !in linked}.map {it to abs(it.startedAt-anchor)}.sortedBy {it.second}
            val best=candidates.firstOrNull() ?: return@forEach
            if(best.second<=5000 && (candidates.size==1 || candidates[1].second-best.second>1000)) {
                linked.add(best.first.id)
                RouteArchiveStore(dir,geometry).register(best.first.id,file.name,best.first.startedAt,"legacy_start_anchor",first.mapId)
            }
        }
    }
    @Synchronized fun load(gameId: Long): StoredRoute? {
        val directory=source(gameId)
        val manifest=File(directory,"game_$gameId.json").takeIf {it.exists()} ?: return null
        val row=JSONObject(manifest.readText());val name=row.getString("file")
        require(validName(name)) {"Invalid saved route filename"}
        val file=File(directory,name).takeIf {it.exists()} ?: return null
        val points=mutableListOf<RoutePoint>();var skipped=0
        file.forEachLine {line -> runCatching {decode(JSONObject(line))}.onSuccess {point ->
            if(point.x in 0f..1f && point.y in 0f..1f && point.round>0)points+=point else skipped++
        }.onFailure {skipped++} }
        // Historical failures produced genuinely empty files. A separate,
        // validated recovery may supply them; never replace a working route.
        if(points.isEmpty())row.optString("recoveredRouteFile").takeIf(::validName)?.let {recoveredName->
            File(directory,recoveredName).takeIf {it.exists()}?.forEachLine {line->runCatching {decode(JSONObject(line))}
                .onSuccess {p->if(p.x in 0f..1f && p.y in 0f..1f && p.round>0 && GameMaps.find(p.mapId)!=null)points+=p else skipped++}
                .onFailure {skipped++}}
        }
        val storedPoints=RoutePointOrder.canonical(filterMapArea(points),geometry)
        val mapId=if(storedPoints.isEmpty())row.optString("mapId",GameMaps.UNKNOWN)
            else storedPoints.map {it.mapId}.distinct().singleOrNull() ?: GameMaps.UNKNOWN
        val routeScale=runCatching {ProjectionScale.read(JSONObject(File(directory,"projection_"+name.removePrefix("route_").removeSuffix(".jsonl")+".json").readText()))}.getOrNull()
        // A route-specific scale from another map is not usable; fall back to the
        // last live calibration for this map instead of silently projecting wrong.
        val scale=routeScale?.takeIf {it.mapId==mapId} ?: mapScale(mapId)
        val id=name.removePrefix("route_").removeSuffix(".jsonl")
        val sightings=mutableListOf<SeatSighting>()
        File(directory,"sightings_$id.jsonl").takeIf {it.exists()}?.forEachLine {line->if(sightings.size<100000)runCatching {SeatSighting.read(JSONObject(line))}.getOrNull()?.let {sightings+=it}}
        File(directory,"recovered_sightings_$id.jsonl").takeIf {it.exists()}?.forEachLine {line->if(sightings.size<100000)runCatching {SeatSighting.read(JSONObject(line))}.getOrNull()?.let {sightings+=it}}
        val recovered=runCatching {
            val j=JSONObject(File(directory,"recovered_$id.json").readText())
            j.keys().asSequence().mapNotNull {key->SpatialEvidence.read("\n@spatial:"+j.getJSONObject(key))?.let {key.toLong() to it}}.toMap()
        }.getOrDefault(emptyMap())
        return StoredRoute(gameId,mapId,storedPoints,skipped,row.optString("reviewNote").takeIf {it.isNotBlank()},scale,sightings,recovered)
    }
    /** Remove points the minimap tracker placed outside the map silhouette and split any
     * segment that lost a middle chunk. Valid routes are returned untouched. */
    private fun filterMapArea(points: List<RoutePoint>): List<RoutePoint> {
        val kept=points.mapNotNull {p->
            val map=geometry(p.mapId)
            if(map!=null)map.fit(p.x,p.y)?.let {p.copy(x=it.x,y=it.y)}
            else p.takeIf {MapAreaMasks.contains(it.mapId,it.x,it.y)!=false}
        }
        if(kept.size==points.size)return kept
        var segment=0;var last:RoutePoint?=null
        return kept.map {p->
            if(last!=null) {
                val gap=p.capturedAt-last.capturedAt>300 ||
                    kotlin.math.hypot((p.x-last.x).toDouble(),(p.y-last.y).toDouble())>
                    maxOf(.025,(p.capturedAt-last.capturedAt)*.0002)
                if(last.segment!=p.segment || gap)segment++
            }
            last=p;p.copy(segment=segment)
        }
    }
    /** Last valid live calibration for a map, used when a historical route has no own scale. */
    @Synchronized fun saveMapScale(scale: ProjectionScale) {
        if(!scale.valid || GameMaps.find(scale.mapId)==null)return
        directory.mkdirs()
        File(directory,"projection_map_${scale.mapId}.json").writeText(scale.json().toString())
    }
    fun mapScale(mapId: String): ProjectionScale? {
        if(GameMaps.find(mapId)==null)return null
        val measured=locations.firstNotNullOfOrNull { dir ->
            runCatching { ProjectionScale.read(JSONObject(File(dir,"projection_map_$mapId.json").readText()))?.takeIf { it.mapId==mapId } }.getOrNull()
        }
        return measured ?: MapProjectionDefaults.get(mapId)
    }
    /** Attach a new sidecar without changing the original route or events. */
    @Synchronized fun attachRecovery(gameId: Long,recoveredName: String,mapId: String,note: String) {
        require(validName(recoveredName) && GameMaps.find(mapId)!=null)
        val directory=source(gameId)
        val manifest=File(directory,"game_$gameId.json");val original=manifest.readText();val row=JSONObject(original)
        require(row.getString("file")!=recoveredName)
        val originalRoute=File(directory,row.getString("file"));require(validName(originalRoute.name) && originalRoute.exists() && originalRoute.length()==0L) {"Original route is not empty"}
        val recovery=File(directory,recoveredName);require(recovery.exists() && recovery.length()>0)
        var count=0;var last=Long.MIN_VALUE
        recovery.forEachLine {line->val p=decode(JSONObject(line));require(p.mapId==mapId && p.round>0 && p.offsetMs>=0 && p.capturedAt>last && p.x in 0f..1f && p.y in 0f..1f);last=p.capturedAt;count++}
        require(count>0)
        val backup=File(directory,"backup_game_${gameId}_${System.currentTimeMillis()}.json");require(!backup.exists());backup.writeText(original)
        manifest.writeText(row.put("recoveredRouteFile",recoveredName).put("mapId",mapId).put("reviewNote",note).put("recoveryMethod","retained_source_minimaps").toString())
    }
    private fun validName(name: String)=name.matches(Regex("route_[a-fA-F0-9-]+\\.jsonl"))
    private fun decode(row: JSONObject)=RoutePoint(row.getInt("round"),row.getLong("capturedElapsedMs"),row.getLong("offsetMs"),
        row.getLong("wallClock"),row.getDouble("x").toFloat(),row.getDouble("y").toFloat(),row.getDouble("confidence").toFloat(),
        row.getString("source"),row.getInt("segment"),if(row.has("relativeX"))row.getDouble("relativeX").toFloat() else null,
        if(row.has("relativeY"))row.getDouble("relativeY").toFloat() else null,row.optLong("motionEpoch"),row.optString("mapId",GameMaps.SHIP),
        if(row.has("breakBefore") && !row.isNull("breakBefore"))row.getBoolean("breakBefore") else null,
        if(row.has("interruptedAfter") && !row.isNull("interruptedAfter"))row.getLong("interruptedAfter") else null)
}
