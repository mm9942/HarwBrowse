package dev.harwbrowse

import org.junit.Test

class LocalDataTest {
    @Test fun optInOnlyAndNoPaths() {
        val history=OriginHistory()
        history.committed("https://a.invalid")
        check(history.entries.isEmpty())
        history.enabled=true
        for (origin in listOf("https://a.invalid","https://bad.onion","https://b.invalid",
            "https://a.invalid","https://x.invalid/?password=private","Ladefehler")) history.committed(origin)
        check(history.entries.toList()==listOf("https://a.invalid","https://b.invalid"))
        history.enabled=false
        history.committed("https://c.invalid")
        check(history.entries.size==2)
    }
    @Test fun boundedAndDistinct() {
        val history=OriginHistory()
        history.enabled=true
        repeat(300) { history.committed("https://h$it.invalid") }
        check(history.entries.size==256 && history.entries.first()=="https://h299.invalid")
        check(Favorites.saved!==Favorites.history)
    }
    @Test fun protectedRunsAndScopes() {
        val p=LocalGroup.Prose
        check(p.valid(p.sample))
        check(!p.valid(listOf("single")))
        for (s in listOf("", "<img>", "a\nb", "x".repeat(129))) check(!p.valid(listOf("a",s,"b")))
        check(LocalGroup.entries.map { it.vault }.distinct().size==3)
    }
}
