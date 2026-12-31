package com.gooseassist.ui

import com.gooseassist.data.UserDataFiles

import android.content.Context
import com.gooseassist.assist.RouteArchiveStore
import com.gooseassist.data.db.GameEntity
import org.json.JSONObject
import java.io.File

internal object ArchiveIndex {
    data class Info(val mapId:String,val rounds:Int)
    private fun stamp(f:File)="${f.name}:${f.length()}:${f.lastModified()}"
    fun summary(context:Context,g:GameEntity,store:RouteArchiveStore):Info {
        val prefs=context.getSharedPreferences("route_cards_v1",Context.MODE_PRIVATE)
        val key=g.id.toString()
        val dir=UserDataFiles(context.filesDir).routeDirectory(g.id)
        val manifest=File(dir,"game_$key.json")
        val row=runCatching {JSONObject(manifest.readText())}.getOrNull() ?: return Info("",0)
        val sources=listOf("file","recoveredRouteFile").mapNotNull {
            val name=row.optString(it)
            if(name.matches(Regex("route_[a-fA-F0-9-]+[.]jsonl")))File(dir,name) else null
        }
        fun version()=g.startedAt.toString()+stamp(manifest)+sources.joinToString {stamp(it)}
        val stampKey=version()
        val cached=prefs.getString(key,null)?.let {runCatching {JSONObject(it)}.getOrNull()}
        if(g.endedAt!=null && cached?.optString("version")==stampKey)
            return Info(cached.optString("map"),cached.optInt("rounds"))
        val route=runCatching {store.load(g.id)}.getOrNull() ?: return Info("",0)
        val info=Info(route.mapId,route.points.map {it.round}.distinct().size)
        if(g.endedAt!=null && stampKey==version())prefs.edit().putString(key,JSONObject()
            .put("version",stampKey).put("map",info.mapId).put("rounds",info.rounds).toString()).apply()
        return info
    }

    fun openingRole(frame:JSONObject,start:Long):String? {
        if(!frame.optBoolean("stateOcrRefreshed") || frame.optLong("wallClock") !in start-5000..start+3000)return null
        val lines=frame.optJSONArray("stateOcr") ?: return null
        val text=(0 until lines.length()).mapNotNull {lines.optJSONObject(it)?.optString("text")?.trim()}
        if("你的角色" !in text)return null
        return text.filter {it=="大白鹅" || it=="肉汁" || it=="肉汁鹅"}.distinct().singleOrNull()
            ?.let {if(it=="大白鹅")"goose" else "gravy"}
    }

    fun roles(context:Context,games:List<GameEntity>):Map<Long,String> {
        val old=games.filter {it.myRole=="gravy" && it.endedAt!=null && it.startedAt<1797350400000L}
        if(old.isEmpty())return emptyMap()
        val prefs=context.getSharedPreferences("opening_roles_v1",Context.MODE_PRIVATE)
        val files=File(context.filesDir,"debug_sessions").listFiles().orEmpty().map {File(it,"frames.jsonl")}.filter {it.isFile}
        return old.mapNotNull {game->
            val key="${game.id}-${game.startedAt}"
            val candidates=files.filter {it.lastModified() in game.startedAt..game.endedAt!!+3600000}
            val signature=candidates.map {stamp(it)+it.parentFile?.name}.sorted().joinToString()
            val saved=prefs.getString(key,null)
            val id=when {
                saved=="goose" || saved=="gravy" -> saved
                saved=="?$signature" -> null
                else -> {
                    val found=mutableSetOf<String>()
                    for(file in candidates)runCatching {
                        file.useLines {lines->
                            for(line in lines) {
                                if("你的角色" !in line)continue
                                val frame=runCatching {JSONObject(line)}.getOrNull() ?: continue
                                if(frame.optLong("wallClock")>game.startedAt+3000)break
                                openingRole(frame,game.startedAt)?.let {found.add(it)}
                            }
                        }
                    }
                    found.singleOrNull().also {prefs.edit().putString(key,it ?: "?$signature").apply()}
                }
            }
            id?.let {game.id to it}
        }.toMap()
    }
}
