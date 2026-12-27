package dev.harwbrowse

import android.content.Context
import dev.harwbrowse.translation.RenderIr

/** No SDK means no capability. Never simulate a provider or dispatch. */
internal object HarwPageProvider {
    suspend fun selected(context:Context):HarwPageChoice? = null
    suspend fun prepare(context:Context,source:String,target:String,ir:RenderIr):HarwPagePermit? = null
}
