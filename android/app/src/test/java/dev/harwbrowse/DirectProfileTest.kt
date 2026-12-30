package dev.harwbrowse

import org.junit.Test

class DirectProfileTest {
    @Test fun switchingAwayClearsTheDirectSessionAndDoesNotSaveAuthorization() {
        val defaults=DirectDefaults()
        check(defaults.route==PageProviderRoute.Shared)
        defaults.select(PageProviderRoute.Direct)
        defaults.own="model-1"
        defaults.pageKey="synthetic-for-this-session"
        defaults.select(PageProviderRoute.Direct)
        check(defaults.pageKey.isNotEmpty())
        val rows=DirectProfile.from(defaults).encode()
        check(defaults.pageKey !in rows)
        defaults.select(PageProviderRoute.Account)
        check(defaults.pageKey.isEmpty())
        check(defaults.route==PageProviderRoute.Account && !defaults.directReady("chat"))
        val restored=DirectDefaults()
        DirectProfile.decode(rows).applyTo(restored)
        check(restored.route==PageProviderRoute.Shared && restored.pageKey.isEmpty())
    }

    @Test fun chatLinkNeverSerializesEitherModel() {
        val defaults=DirectDefaults()
        defaults.own="private-name"
        defaults.linkChat=true
        defaults.target=Target.English
        val encoded=DirectProfile.from(defaults).encode()
        check("private-name" !in encoded)
        val restored=DirectDefaults()
        DirectProfile.decode(encoded).applyTo(restored)
        check(restored.target==Target.English && restored.resolve("")=="")
        check(restored.resolve("selected-chat")=="selected-chat")
    }

    @Test fun exactProviderAndSchemaOnly() {
        val saved=DirectProfile(Target.Deutsch,false,"model-1")
        val rows=saved.encode()
        check(DirectProfile.decode(rows)==saved)
        listOf("v2","untrusted","invalid","unknown","sk-synthetic").forEachIndexed {i,v->
            check(runCatching {DirectProfile.decode(rows.toMutableList().apply {this[i]=v})}.isFailure)
        }
        check(runCatching {DirectProfile.decode(rows+"extra")}.isFailure)
        check(runCatching {saved.copy(linked=true).encode()}.isFailure)
    }
}
