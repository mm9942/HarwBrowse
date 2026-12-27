package dev.harwbrowse

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class FullWiringTest {
    @Test fun noFallbackOrImplicitChatLink() {
        val d=DirectDefaults()
        check(d.resolve("chat")=="" && d.target==Target.Deutsch)
        d.own="translation"
        check(d.resolve("chat")=="translation")
        d.linkChat=true
        check(d.resolve("")=="" && d.resolve("chat")=="chat")
        d.linkChat=false
        check(d.resolve("changed")=="translation")
    }

    @Test fun exactEditionLanguageAndSectionOnly() {
        val s=TermScope("series","work","first","ja")
        val t=LocalTerm(s,"chapter 1","Name","青","Ao")
        check(LocalTerm.decode(t.encode())==t)
        val others=listOf(s.copy(work="other"),s.copy(series="other"),s.copy(edition="later"),
            s.copy(language="en")).map {t.copy(scope=it)}+t.copy(section="chapter 3")
        check(LocalTerms.select(others+t,s,t.section)==listOf(t))
        check(runCatching {t.copy(value="x\ny").encode()}.isFailure)
    }

    @Test fun sparseReadsCannotBecomeACompleteFrontier() {
        val ordered=(1..4).map {PieceRef("r","edition",Occurrence.Chapter("chapter"),it,
            0..Int.MAX_VALUE,"group","hash",1)}
        val done=ordered.take(3).toSet()
        check(Disclosure(emptySet(),done).readerPrefix(ordered)==0)
        check(Disclosure(setOf(ordered[0]),done).readerPrefix(ordered)==1)
        val sparse=Disclosure(setOf(ordered[0],ordered[2]),done)
        check(sparse.readerPrefix(ordered)==1)
        check(sparse.readerPrefix(ordered+ordered[0])==0)
        check(ordered.first().endExclusive()==2147483648L)
    }
}
