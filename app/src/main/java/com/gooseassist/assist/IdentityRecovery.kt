package com.gooseassist.assist

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.gooseassist.data.db.GameEntity
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Runs on IO. Never publish a partial grid or replace a user's correction. */
internal object IdentityRecovery {
    private val lock=Mutex()
    private var bank:IdentityGrid?=null
    private val repo get()=ServiceLocator.gameRepository

    internal suspend fun scan(context:Context,frame:Bitmap):IdentityGrid.Grid? {
        if(!com.gooseassist.BuildConfig.HAS_VISION)return null
        if(frame.width<1100 || frame.height*2560L<frame.width*940L)return null
        val model=bank ?: context.assets.open("vision/settlement_features.bin").use {IdentityGrid(it)}.also {bank=it}
        val scaled=if(frame.width==2560)frame else Bitmap.createScaledBitmap(frame,2560,
            (frame.height*2560L/frame.width).toInt(),true)
        try {
            val pixels=CatalogSettlementReader.gray(scaled,2560,940)
            val first=model.read(pixels,allowPartial=true) ?: return null
            val complete=CatalogSettlementReader.complete(context,scaled,pixels,first)
            return complete.takeIf {it.roles.size>=4}
        } finally {if(scaled!==frame)scaled.recycle()}
    }

    suspend fun history(context:Context) {
        val games=repo.games().first()
        for(game in games) {
            if(game.endedAt==null || game.training)continue
            val saved=File(context.noBackupFilesDir,"settlement-${game.id}.jpg")
            if(!saved.isFile && (!game.myRole.isNullOrBlank() || game.sample))continue
            runCatching {recover(context,game)}.onFailure {Log.w("GooseIdentity","历史核对失败 ${game.id}",it)}
        }
    }

    suspend fun afterCapture(context:Context,id:Long) {
        val game=repo.gameById(id).first() ?: return
        recover(context,game)
    }

    private suspend fun recover(context:Context,game:GameEntity)=lock.withLock {
        val id=game.id
        val roles=ServiceLocator.rolesRepository.all().associate {it.id to it.name}
        val file=File(context.noBackupFilesDir,"settlement-$id.jpg")
        val prefs=context.getSharedPreferences("identity_recovery",Context.MODE_PRIVATE)
        val key="grid2-$id-${game.startedAt}"
        val stamp="${file.lastModified()}-${file.length()}"
        val self=context.getSharedPreferences("confirmed_game_seats",Context.MODE_PRIVATE).getInt(id.toString(),0)
        if(file.isFile && !SettlementPage.isShowcase(context,id) && prefs.getString(key,null)!=stamp) {
            val frame=SettlementPage.read(context,id) ?: return@withLock
            val grid=try {scan(context,frame)} finally {frame.recycle()}
            if(grid!=null && repo.gameById(id).first()?.startedAt==game.startedAt &&
                stamp=="${file.lastModified()}-${file.length()}") {
                val additions=grid.roles.mapNotNull {(seat,role)->
                    val name=roles[role] ?: return@mapNotNull null
                    ResultPlayer(id,seat,null,role,name)
                }
                LocalRoster.fillGrid(context,id,grid.count,additions)
                if(game.myRole.isNullOrBlank())grid.roles[self]?.takeIf {it in roles}?.let {repo.fillMyRole(id,it)}
                prefs.edit().putString(key,stamp).apply()
                Log.i("GooseIdentity","game=$id matched=${additions.size} shift=${grid.shift}")
            }
        }
        val end=game.endedAt ?: return@withLock
        if(!game.myRole.isNullOrBlank() || game.sample || !repo.gameById(id).first()?.myRole.isNullOrBlank())return@withLock
        val captures=File(context.filesDir,"debug_sessions").listFiles().orEmpty()
            .filter {File(it,"frames.jsonl").lastModified() in game.startedAt..end+3600000}
        val known=roles.map {it.value to it.key}
        val recovered=captures.mapNotNull {OwnRoleArchive.read(it,game.startedAt,end,known)}.distinct().singleOrNull()
        if(recovered!=null)repo.fillMyRole(id,recovered)
    }
}
