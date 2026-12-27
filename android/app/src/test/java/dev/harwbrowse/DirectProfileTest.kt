package dev.harwbrowse

import org.junit.Test

class DirectProfileTest {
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
