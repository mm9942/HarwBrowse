package dev.harwbrowse

import android.content.Context
import dev.harw.mobile.HarwLocalTranslation
import dev.harw.mobile.HarwLocalPageTranslation
import dev.harw.mobile.HarwLocalDocumentTranslation
import dev.harw.mobile.HarwLocalChat
import dev.harw.mobile.HarwExternalDocumentTranslation
import dev.harw.mobile.HarwExternalChat
import dev.harw.mobile.AppProviderRole
import dev.harwbrowse.translation.RenderIr
import dev.harwbrowse.translation.Semantic
import uniffi.harw_mobile_ffi.LocalPageFrame
import uniffi.harw_mobile_ffi.LocalPageLiteral
import uniffi.harw_mobile_ffi.LocalPageRole
import uniffi.harw_mobile_ffi.MobileException

/** Live WebView projection adapter. Harwness owns the shared Rust IR compiler,
 * provider admission and model dispatch. Renderer IDs remain local. */
internal object HarwPageProvider {
    // A missing ABI or JNA loader is a capability failure, not a model being
    // configured. Probe once off the UI thread, without credentials or network.
    private val nativeReady by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        try {
            val pointerSize=com.sun.jna.Native.POINTER_SIZE
            System.loadLibrary("harw_mobile_ffi")
            pointerSize==4||pointerSize==8
        } catch (_:LinkageError) {false}
          catch (_:SecurityException) {false}
    }
    suspend fun runtimeAvailable():Boolean=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){nativeReady}
    suspend fun selected(context:Context):HarwPageChoice? {
        if(!runtimeAvailable())return null
        val external=HarwExternalDocumentTranslation.selected(context,AppProviderRole.TRANSLATION)
        return if(external!=null)HarwPageChoice(external.provider,external.model,external.accountRef)
        else HarwLocalTranslation.selected(context)?.let { HarwPageChoice(it.provider,it.model) }
    }


    private fun role(value:Semantic)=when(value) {
        Semantic.Menu->LocalPageRole.MENU
        Semantic.Button->LocalPageRole.BUTTON
        Semantic.Navigation->LocalPageRole.NAVIGATION
        Semantic.Label->LocalPageRole.LABEL
        Semantic.Heading->LocalPageRole.HEADING
        Semantic.Prose->LocalPageRole.PROSE
        Semantic.Footnote->LocalPageRole.FOOTNOTE
    }
    internal fun frame(ir:RenderIr)=LocalPageFrame(ir.surface,ir.navigation,ir.epoch.toULong(),ir.revision.toULong(),
        ir.slots.map {LocalPageLiteral(it.id.toULong(),it.group.toULong(),role(it.semantic),it.text)})

    suspend fun prepare(context:Context,source:String,target:String,ir:RenderIr):HarwPagePermit? {
        if(!runtimeAvailable())return null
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
    private fun progress(value:uniffi.harw_mobile_ffi.DocumentProgress?):DocumentRunProgress? =
        value?.let{DocumentRunProgress(it.tasks.map{row->DocumentTaskStatus(row.index.toInt(),row.firstLiteral.toInt(),row.lastLiteral.toInt(),
            when(row.phase){
                uniffi.harw_mobile_ffi.DocumentTaskPhase.PENDING->DocumentTaskPhase.Pending
                uniffi.harw_mobile_ffi.DocumentTaskPhase.RUNNING->DocumentTaskPhase.Running
                uniffi.harw_mobile_ffi.DocumentTaskPhase.VALIDATED->DocumentTaskPhase.Validated
                uniffi.harw_mobile_ffi.DocumentTaskPhase.RETIRED->DocumentTaskPhase.Retired
            })})}

    suspend fun prepareDocument(context:Context,source:String,target:String,ir:RenderIr,
                                choice:HarwPageChoice,owner:ChatGptProvider?,admitted:()->Boolean):HarwDocumentPermit? {
        if(!runtimeAvailable())return null
        if(choice.accountRef!=null)return prepareExternalDocument(context,source,target,ir,choice,owner,admitted)
        val native=HarwLocalDocumentTranslation.prepare(context,source,target,frame(ir))
        return try {
            check(native.review.sourceLocale==source && native.review.targetLocale==target)
            object:HarwDocumentPermit {
                override val review=HarwDocumentReview(HarwPageChoice(native.review.provider,native.review.model),native.review.endpoint,
                    native.review.valuesCount.toInt(),native.review.plannedRequests.toInt(),native.review.totalInputBytes.toInt(),native.review.reservedOutputTokens.toInt(),native.review.parallelism.toInt())
                override fun progress()=HarwPageProvider.progress(native.progress())
                override suspend fun execute(fresh:RenderIr,verify:suspend ()->Boolean):List<String> {
                    check(fresh==ir && verify())
                    val patches=try {native.executeConfirmed(frame(fresh)).patches}
                    catch(e:MobileException.Internal) {throw TranslationDispatchException(TranslationDispatchFault.fromNativeDetail(e.detail))}
                    check(patches.size==ir.slots.size && patches.zip(ir.slots).all {(result,slot)->
                        result.id==slot.id.toULong() && result.group==slot.group.toULong() && result.role==role(slot.semantic)})
                    return patches.map{it.value}
                }
                override fun cancel()=native.cancel()
                override fun close()=native.close()
            }
        } catch(e:Throwable){native.close();throw e}
    }

    private suspend fun prepareExternalDocument(context:Context,source:String,target:String,ir:RenderIr,
                                               choice:HarwPageChoice,owner:ChatGptProvider?,admitted:()->Boolean):HarwDocumentPermit? {
        if(!admitted())return null
        if(choice.provider!="chatgpt-plan"||choice.accountRef==null||owner==null)return null
        val lease=owner.externalLease(choice.accountRef,choice.model) ?:return null
        val native=try{HarwExternalDocumentTranslation.prepare(context,
            HarwExternalDocumentTranslation.Companion.Choice(choice.provider,choice.accountRef,choice.model),
            source,target,frame(ir))}catch(e:Throwable){owner.retireExternal(lease);throw e}
        return try{
            val reviewed=native.review
            check(reviewed.provider==choice.provider&&reviewed.account==choice.accountRef&&reviewed.model==choice.model&&
                reviewed.sourceLocale==source&&reviewed.targetLocale==target&&owner.externalLive(lease))
            object:HarwDocumentPermit {
                override val review=HarwDocumentReview(choice,"ChatGPT · Responses",reviewed.valuesCount.toInt(),
                    reviewed.plannedRequests.toInt(),reviewed.totalInputBytes.toInt(),reviewed.reservedOutputTokens.toInt(),reviewed.parallelism.toInt())
                override fun progress()=HarwPageProvider.progress(native.progress())
                override suspend fun execute(fresh:RenderIr,verify:suspend ()->Boolean):List<String>{
                    check(fresh==ir)
                    val frozen=frame(fresh)
                    dispatchExternalDocumentBatches(review.requests,verify,{admitted() && owner.externalLive(lease)},
                        take={index->try{native.takeConfirmedBatch(frozen,index.toUInt())}
                            catch(e:MobileException.Internal){throw TranslationDispatchException(TranslationDispatchFault.fromNativeDetail(e.detail))}},
                        request={batch->
                            // Only the shared IR payload, never source URL or credentials.
                            owner.externalResponse(lease,batch.inputJson,batch.instruction,batch.outputLimit.toInt(),batch.count.toInt()){
                                admitted() && native.isCurrent(frozen) && admitted()
                            }
                        },accept={index,answer->try{native.acceptBatch(frozen,index.toUInt(),answer.text,answer.outputTokens.toULong())}
                            catch(e:MobileException.Internal){throw TranslationDispatchException(TranslationDispatchFault.fromNativeDetail(e.detail))}})
                    check(verify()&&admitted()&&owner.externalLive(lease))
                    val patches=try{native.finishConfirmed(frozen)}catch(e:MobileException.Internal){throw TranslationDispatchException(TranslationDispatchFault.fromNativeDetail(e.detail))}
                    check(patches.size==ir.slots.size&&patches.zip(ir.slots).all{(result,slot)->
                        result.id==slot.id.toULong()&&result.group==slot.group.toULong()&&result.role==role(slot.semantic)})
                    return patches.map{it.value}
                }
                override fun cancel(){owner.retireExternal(lease);native.cancel()}
                override fun close(){owner.retireExternal(lease);native.close()}
            }
        }catch(e:Throwable){owner.retireExternal(lease);native.close();throw e}
    }

    suspend fun selectedChat(context:Context):HarwPageChoice? {
        if(!runtimeAvailable())return null
        val external=HarwExternalDocumentTranslation.selected(context,AppProviderRole.CHAT)
        return if(external!=null)HarwPageChoice(external.provider,external.model,external.accountRef)
        else HarwLocalChat.selected(context)?.let{HarwPageChoice(it.provider,it.model)}
    }
    suspend fun prepareChat(context:Context,prompt:String,choice:HarwPageChoice,owner:ChatGptProvider?):HarwChatPermit? {
        if(!runtimeAvailable())return null
        if(choice.accountRef!=null)return prepareExternalChat(context,prompt,choice,owner)
        val native=try{HarwLocalChat.prepare(context,prompt)}
            catch(e:MobileException.Internal){throw TranslationDispatchException(TranslationDispatchFault.fromNativeDetail(e.detail))}
        return try {
            object:HarwChatPermit {
                override val review=HarwChatReview(HarwPageChoice(native.review.provider,native.review.model),native.review.endpoint,native.review.inputBytes.toInt())
                override suspend fun execute(freshPrompt:String)=try{native.executeConfirmed(freshPrompt).text}
                    catch(e:MobileException.Internal){throw TranslationDispatchException(TranslationDispatchFault.fromNativeDetail(e.detail))}
                override fun cancel()=native.cancel()
                override fun close()=native.close()
            }
        }catch(e:Throwable){native.close();throw e}
    }

    private suspend fun prepareExternalChat(context:Context,prompt:String,choice:HarwPageChoice,
                                           owner:ChatGptProvider?):HarwChatPermit? {
        if(choice.provider!="chatgpt-plan"||choice.accountRef==null||owner==null)return null
        val lease=owner.externalLease(choice.accountRef,choice.model)?:return null
        val native=try{HarwExternalChat.prepare(context,
            HarwExternalDocumentTranslation.Companion.Choice(choice.provider,choice.accountRef,choice.model),prompt)}
            catch(e:MobileException.Internal){owner.retireExternal(lease);throw TranslationDispatchException(TranslationDispatchFault.fromNativeDetail(e.detail))}
            catch(e:Throwable){owner.retireExternal(lease);throw e}
        return try{
            val reviewed=native.review
            if(reviewed.provider!=choice.provider||reviewed.account!=choice.accountRef||reviewed.model!=choice.model||
                reviewed.inputBytes.toInt()!=prompt.encodeToByteArray().size||!owner.externalLive(lease))
                throw TranslationDispatchException(TranslationDispatchFault.RouteUnavailable)
            object:HarwChatPermit{
                override val review=HarwChatReview(choice,"ChatGPT · Responses",reviewed.inputBytes.toInt())
                override suspend fun execute(freshPrompt:String):String{
                    if(freshPrompt!=prompt||!owner.externalLive(lease))
                        throw TranslationDispatchException(TranslationDispatchFault.RouteUnavailable)
                    val request=try{native.takeConfirmed(freshPrompt)}
                        catch(e:MobileException.Internal){throw TranslationDispatchException(TranslationDispatchFault.fromNativeDetail(e.detail))}
                    val answer=owner.externalResponse(lease,request.prompt,request.instruction,request.outputLimit.toInt()){
                        native.isCurrent(freshPrompt)
                    }
                    if(!owner.externalLive(lease))throw TranslationDispatchException(TranslationDispatchFault.RouteUnavailable)
                    return try{native.finishConfirmed(freshPrompt,answer.text,answer.outputTokens.toULong())}
                        catch(e:MobileException.Internal){throw TranslationDispatchException(TranslationDispatchFault.fromNativeDetail(e.detail))}
                }
                override fun cancel(){owner.retireExternal(lease);native.cancel()}
                override fun close(){owner.retireExternal(lease);native.close()}
            }
        }catch(e:Throwable){owner.retireExternal(lease);native.close();throw e}
    }

}
