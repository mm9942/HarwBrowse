package dev.harwbrowse

import android.content.Context
import dev.harwbrowse.translation.RenderIr

/** No SDK means no capability. Never simulate a provider or dispatch. */
internal object HarwPageProvider {
    suspend fun runtimeAvailable():Boolean=false
    suspend fun selectedChat(context:Context):HarwPageChoice? = null
    suspend fun prepareChat(context:Context,prompt:String,choice:HarwPageChoice,owner:ChatGptProvider?):HarwChatPermit? = null
    suspend fun selected(context:Context):HarwPageChoice? = null
    suspend fun prepareDocument(context:Context,source:String,target:String,ir:RenderIr,choice:HarwPageChoice,owner:ChatGptProvider?,admitted:()->Boolean):HarwDocumentPermit? = null
    suspend fun prepare(context:Context,source:String,target:String,ir:RenderIr):HarwPagePermit? = null
}
