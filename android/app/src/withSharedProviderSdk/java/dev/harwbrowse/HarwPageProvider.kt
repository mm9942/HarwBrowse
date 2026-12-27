package dev.harwbrowse

import android.content.Context
import dev.harw.mobile.HarwLocalTranslation
import dev.harw.mobile.HarwLocalPageTranslation
import dev.harw.mobile.HarwLocalDocumentTranslation
import dev.harw.mobile.HarwLocalChat
import dev.harwbrowse.translation.RenderIr
import dev.harwbrowse.translation.Semantic
import uniffi.harw_mobile_ffi.LocalPageFrame
import uniffi.harw_mobile_ffi.LocalPageLiteral
import uniffi.harw_mobile_ffi.LocalPageRole

/** Live WebView projection adapter. Harwness owns the shared Rust IR compiler,
 * provider admission and model dispatch. Renderer IDs remain local. */
internal object HarwPageProvider {
    suspend fun selected(context:Context):HarwPageChoice? =
        HarwLocalTranslation.selected(context)?.let { HarwPageChoice(it.provider,it.model) }

    private fun role(value:Semantic)=when(value) {
        Semantic.Menu->LocalPageRole.MENU
        Semantic.Button->LocalPageRole.BUTTON
        Semantic.Navigation->LocalPageRole.NAVIGATION
        Semantic.Label->LocalPageRole.LABEL
        Semantic.Heading->LocalPageRole.HEADING
        Semantic.Prose->LocalPageRole.PROSE
        Semantic.Footnote->LocalPageRole.FOOTNOTE
    }
    private fun frame(ir:RenderIr)=LocalPageFrame(ir.surface,ir.navigation,ir.epoch.toULong(),ir.revision.toULong(),
        ir.slots.map {LocalPageLiteral(it.id.toULong(),it.group.toULong(),role(it.semantic),it.text)})

    suspend fun prepare(context:Context,source:String,target:String,ir:RenderIr):HarwPagePermit? {
        val native=HarwLocalPageTranslation.prepare(context,source,target,frame(ir))
        return try {
            check(native.review.sourceLocale==source && native.review.targetLocale==target)
            object:HarwPagePermit {
                override val review=HarwPageReview(HarwPageChoice(native.review.provider,native.review.model),
                    native.review.endpoint,native.review.valuesCount.toInt(),native.review.maxOutputTokens.toInt())
                override suspend fun execute(fresh:RenderIr):List<String> {
                    check(fresh==ir)
                    val patch=native.executeConfirmed(frame(fresh)).patches
                    check(patch.size==ir.slots.size && patch.zip(ir.slots).all {(result,slot)->
                        result.id==slot.id.toULong() && result.group==slot.group.toULong() && result.role==role(slot.semantic)
                    })
                    return patch.map {it.value}
                }
                override fun cancel()=native.cancel()
                override fun close()=native.close()
            }
        } catch(e:Throwable) {native.close();throw e}
    }
    suspend fun prepareDocument(context:Context,source:String,target:String,ir:RenderIr):HarwDocumentPermit? {
        val native=HarwLocalDocumentTranslation.prepare(context,source,target,frame(ir))
        return try {
            check(native.review.sourceLocale==source && native.review.targetLocale==target)
            object:HarwDocumentPermit {
                override val review=HarwDocumentReview(HarwPageChoice(native.review.provider,native.review.model),native.review.endpoint,
                    native.review.valuesCount.toInt(),native.review.plannedRequests.toInt(),native.review.totalInputBytes.toInt(),native.review.reservedOutputTokens.toInt())
                override suspend fun execute(fresh:RenderIr):List<String> {
                    check(fresh==ir)
                    val patches=native.executeConfirmed(frame(fresh)).patches
                    check(patches.size==ir.slots.size && patches.zip(ir.slots).all {(result,slot)->
                        result.id==slot.id.toULong() && result.group==slot.group.toULong() && result.role==role(slot.semantic)})
                    return patches.map{it.value}
                }
                override fun cancel()=native.cancel()
                override fun close()=native.close()
            }
        } catch(e:Throwable){native.close();throw e}
    }

    suspend fun selectedChat(context:Context):HarwPageChoice? = HarwLocalChat.selected(context)?.let{HarwPageChoice(it.provider,it.model)}
    suspend fun prepareChat(context:Context,prompt:String):HarwChatPermit? {
        val native=HarwLocalChat.prepare(context,prompt)
        return try {
            object:HarwChatPermit {
                override val review=HarwChatReview(HarwPageChoice(native.review.provider,native.review.model),native.review.endpoint,native.review.inputBytes.toInt())
                override suspend fun execute(freshPrompt:String)=native.executeConfirmed(freshPrompt).text
                override fun cancel()=native.cancel()
                override fun close()=native.close()
            }
        }catch(e:Throwable){native.close();throw e}
    }

}
