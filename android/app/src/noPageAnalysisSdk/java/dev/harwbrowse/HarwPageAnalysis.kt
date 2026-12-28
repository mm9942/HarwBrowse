package dev.harwbrowse

import android.content.Context
import dev.harwbrowse.translation.RenderIr

/** The default and older verified SDK variants expose no analysis transport. */
internal object HarwPageAnalysis {
    val available = false
    suspend fun configuration(context: Context, owner: ChatGptProvider?): PageRoleConfiguration =
        PageRoleConfiguration(emptySet(), emptySet())

    suspend fun prepare(
        context: Context, frame: RenderIr, target: String, translation: HarwPageChoice,
        roles: Set<PageAnalysisRole>, owner: ChatGptProvider?, current: () -> Boolean
    ): PageAnalysisJob = error("Page analysis bindings unavailable")
}
