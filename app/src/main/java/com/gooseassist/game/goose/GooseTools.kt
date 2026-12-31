package com.gooseassist.game.goose

import com.gooseassist.harness.session.AgentSessionProvider
import com.gooseassist.harness.tools.QueryRouteTool
import com.gooseassist.harness.tools.QueryTimelineTool
import com.gooseassist.harness.tools.ToolRegistry
import com.gooseassist.harness.tools.*
import com.gooseassist.assist.ServiceLocator

/** 鹅鸭杀第一批 Agent 工具。 */
object GooseTools {
    fun create(session: AgentSessionProvider): ToolRegistry = ToolRegistry(
        listOf(
            QueryRouteTool(session),
            QueryTimelineTool(session),
            QueryMeetingBriefTool(session),
            QueryPlayerEvidenceTool(session, ServiceLocator.rolesRepository.all().associate { it.id to it.name }),
            QueryRoleIntelTool(session),
            QueryTrackerRouteTool(session),
            QuerySkillCooldownsTool(session),
            QueryEngineerEventsTool(session),
            QueryScanComparisonTool(session),
            QueryPlayerClaimsTool(session, ServiceLocator.rolesRepository.all().associate { it.id to it.name }),
            QuerySkillOpportunitiesTool(session),
            QueryRoleKnowledgeTool(ServiceLocator.rolesRepository.all().map { r ->
                RoleKnowledge(r.id, r.name, r.faction, ServiceLocator.skillManual.byId(r.id)?.attrs.orEmpty().toMap() + ServiceLocator.roleUiReference.attributes(r.id))
            }),
            QueryMapKnowledgeTool(),
        ).let { tools->
            (tools+QueryReviewCorrectionsTool(session)).map { tool ->
                if(tool is QueryRoleKnowledgeTool || tool is QueryMapKnowledgeTool || tool is QueryReviewCorrectionsTool) tool
                else ReviewAwareTool(tool,session)
            } },
    )
}
