package com.gooseassist.assist

import com.gooseassist.data.UserDataFiles

import android.app.Application
import com.gooseassist.data.TemplateStore
import com.gooseassist.data.LieModelStore
import com.gooseassist.data.RevealedRolesStore
import com.gooseassist.data.SpeechStyleStore
import com.gooseassist.data.VoicePrintStore
import com.gooseassist.data.db.AppDatabase
import com.gooseassist.data.llm.LlmSettings
import com.gooseassist.data.repo.GameRepository
import com.gooseassist.data.roles.RolesRepository
import com.gooseassist.data.roles.SkillManual
import com.gooseassist.harness.context.GameWorldStateStore
import com.gooseassist.harness.events.GameEventBus

/**
 * 手动依赖注入容器（项目规模小，不引入 Hilt）。
 */
object ServiceLocator {
    lateinit var navigationMaps: NavigationMaps
        private set
    fun hasRouteArchives()=::routeArchiveStore.isInitialized
    lateinit var reviewCorrections: com.gooseassist.review.ReviewCorrectionStore
        private set
    lateinit var evidenceStore: EvidenceStore
        private set
    lateinit var routeArchiveStore: RouteArchiveStore
        private set

    lateinit var templateStore: TemplateStore
        private set
    lateinit var gameRepository: GameRepository
        private set
    lateinit var rolesRepository: RolesRepository
        private set
    lateinit var skillManual: SkillManual
        private set
    lateinit var roleCooldownCatalog: RoleCooldownCatalog
        private set
    val roleCooldownCatalogReady: Boolean get() = ::roleCooldownCatalog.isInitialized
    lateinit var roleUiReference: com.gooseassist.data.roles.RoleUiReference
        private set

    /** V3.0：事件总线与 World State，Agent 的唯一事实入口 */
    lateinit var eventBus: GameEventBus
        private set
    lateinit var worldState: GameWorldStateStore
        private set

    fun init(app: Application) {
        MapAreaMasks.init(app)
        navigationMaps=NavigationMaps(app)
        reviewCorrections = com.gooseassist.review.ReviewCorrectionStore(java.io.File(app.filesDir,"review_corrections"))
        eventBus = GameEventBus()
        worldState = GameWorldStateStore(eventBus)
        evidenceStore=EvidenceStore(app)
        routeArchiveStore=RouteArchiveStore(UserDataFiles(app.filesDir).routes)
        templateStore = TemplateStore(app)
        val db = AppDatabase.get(app)
        gameRepository = GameRepository(db) {id -> LocalRoster.forget(app,id)}
        rolesRepository = RolesRepository(app)
        skillManual = SkillManual(app)
        roleCooldownCatalog = RoleCooldownCatalog(app)
        roleUiReference = com.gooseassist.data.roles.RoleUiReference(app)
        LlmSettings.init(app)
        RevealedRolesStore.init(app)
        VoicePrintStore.init(app)
        LieModelStore.init(app)
        SpeechStyleStore.init(app)
    }
}
