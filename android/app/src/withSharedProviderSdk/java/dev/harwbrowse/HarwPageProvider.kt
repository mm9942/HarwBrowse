package dev.harwbrowse

import android.content.Context
import dev.harw.mobile.HarwLocalTranslation

/** Presentation adapter only. Provider resolution, credentials, compiler,
 * network dispatch and response decoding all belong to the shared Harwness SDK. */
internal object HarwPageProvider {
    suspend fun selected(context:Context):HarwPageChoice? =
        HarwLocalTranslation.selected(context)?.let { HarwPageChoice(it.provider,it.model) }

    suspend fun prepare(context:Context,source:String,target:String,values:List<String>):HarwPagePermit? {
        val native=HarwLocalTranslation.prepare(context,source,target,values)
        return try {
            check(native.review.sourceLocale==source && native.review.targetLocale==target)
            object:HarwPagePermit {
                override val review=HarwPageReview(HarwPageChoice(native.review.provider,native.review.model),
                    native.review.endpoint,native.review.valuesCount.toInt(),native.review.maxOutputTokens.toInt())
                override suspend fun execute():List<String> = native.executeConfirmed().values
                override fun cancel()=native.cancel()
                override fun close()=native.close()
            }
        } catch(e:Throwable) {native.close();throw e}
    }
}
