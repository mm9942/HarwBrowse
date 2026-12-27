package dev.harwbrowse

import org.junit.Assert.*
import org.junit.Test

class PrivateProfilePolicyTest {
    @Test fun onlyAppGeneratedPrivateNamesAreEligibleForColdCleanup() {
        val a=PrivateProfileNames.fresh()
        val b=PrivateProfileNames.fresh()
        assertNotEquals(a,b)
        assertTrue(PrivateProfileNames.owns(a))
        assertTrue(PrivateProfileNames.owns(b))
        listOf("Default","private","harwbrowse-private-v1-customer",a+"/extra",
            "harwbrowse-private-v2-00000000-0000-0000-0000-000000000000")
            .forEach {assertFalse(PrivateProfileNames.owns(it))}
    }
    @Test fun privateTabsCannotEnterNormalStorageOrWebsiteGroups() {
        val normal=TabRow("normal","https://sample.invalid","Normal",0,2,1,false,"topic")
        val isolated=normal.copy(id="isolated",title="Privat",created=1,pinned=true,privateScope=true)
        assertEquals(1,TabLayout.snapshot(listOf(normal,isolated),TabSort.Newest,emptyList()).size)
        assertEquals(listOf(normal),homeGroups(listOf(normal,isolated),"other",emptyList(),true).flatMap{it.second})
        assertEquals(2,quickProjection(listOf(normal,isolated),true).size)
        assertEquals(2,overviewGroups(listOf(normal,isolated),OverviewGrouping.Site).size)
        assertTrue(overviewGroups(listOf(normal,isolated),OverviewGrouping.Site).any{it.first=="Privat"})
        assertTrue(TabLayout.snapshot(listOf(isolated),TabSort.Newest,emptyList()).isEmpty())
    }
    @Test fun privateOmniboxDoesNotRequestOnlineSuggestionsOrNormalHistory() {
        val sources=OmniSources(OmniScope.Private,"private",emptyList(),
            listOf("https://favorite.invalid"),listOf("https://history.invalid"),true)
        assertFalse(Omnibox.canRequest("ordinary query",sources,OmniEngine.DuckDuckGo,true,true,false))
        val rows=Omnibox.rows("favorite",sources,OmniEngine.DuckDuckGo,emptyList())
        assertFalse(rows.any{it.kind==OmniKind.Favorite || it.kind==OmniKind.History || it.kind==OmniKind.Online})
    }
}
