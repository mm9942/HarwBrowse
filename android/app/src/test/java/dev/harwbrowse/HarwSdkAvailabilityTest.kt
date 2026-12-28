package dev.harwbrowse

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class HarwSdkAvailabilityTest {
    @Test fun hostWithoutAndroidNativeAbiHasNoProviderCapability()=runBlocking {
        val context=RuntimeEnvironment.getApplication()
        assertFalse(HarwPageProvider.runtimeAvailable())
        assertNull(HarwPageProvider.selected(context))
        assertNull(HarwPageProvider.selectedChat(context))
        assertNull(HarwPageProvider.prepareChat(context,"Synthetic",HarwPageChoice("example","model"),null))
        assertFalse(HarwPageProvider.runtimeAvailable())
    }
}
