package dev.harwbrowse

import android.content.Context

/** No SDK means no capability. Never simulate a provider or dispatch. */
internal object HarwPageProvider {
    suspend fun selected(context:Context):HarwPageChoice? = null
    suspend fun prepare(context:Context,source:String,target:String,values:List<String>):HarwPagePermit? = null
}
