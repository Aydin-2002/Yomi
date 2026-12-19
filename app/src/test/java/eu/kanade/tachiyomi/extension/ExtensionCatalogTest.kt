package eu.kanade.tachiyomi.extension

import eu.kanade.tachiyomi.extension.model.Extension
import io.kotest.matchers.shouldBe
import mihon.domain.extension.model.ContentWarning
import mihon.domain.extension.model.ExtensionStore
import org.junit.jupiter.api.Test

class ExtensionCatalogTest {
    private val original = ExtensionStore("a", "A", "A", "one", ExtensionStore.Contact("a", null), false, null)
    private val mirror = original.copy(indexUrl = "b")
    private val other = original.copy(indexUrl = "c", signingKey = "two")
    private val installed = Extension.Loaded(
        name = "Reader",
        pkgName = "reader",
        versionName = "2",
        versionCode = 2,
        libVersion = 1.4,
        lang = "en",
        contentWarning = ContentWarning.SAFE,
        isShared = false,
        signatures = listOf("one"),
        pkgFactory = null,
        sources = emptyList(),
    )
    private val listing = Extension.Available(
        name = "Reader",
        pkgName = "reader",
        versionName = "3",
        versionCode = 3,
        libVersion = 1.4,
        lang = "en",
        contentWarning = ContentWarning.SAFE,
        sources = emptyList(),
        apkUrl = "reader.apk",
        iconUrl = "reader.png",
        store = mirror,
    )

    @Test
    fun `a different signing key or package never wins`() {
        val wrongKey = listing.copy(store = other, versionCode = 99)
        val unrelated = listing.copy(pkgName = "another", versionCode = 100)
        val catalog = ExtensionCatalog(listOf(wrongKey, unrelated, listing))
        catalog.updateFor(installed) shouldBe listing
        val result = catalog.status(installed, listOf(other, original, mirror))
        result.store shouldBe mirror
        result.hasUpdate shouldBe true
        result.isObsolete shouldBe false
        val incompatible = ExtensionCatalog(listOf(wrongKey, unrelated))
        incompatible.updateFor(installed) shouldBe null
        incompatible.status(installed, listOf(other)).isObsolete shouldBe true
    }

    @Test
    fun `mirrors retain library version tiebreaking and store order`() {
        val higherLib = listing.copy(libVersion = 1.5, store = original)
        val listings = listOf(listing, higherLib)
        val catalog = ExtensionCatalog(listings)
        catalog.updateFor(installed) shouldBe installed.findUpdate(listings)
        catalog.storeFor(installed, listOf(mirror, original)) shouldBe mirror
        catalog.storeFor(installed, listOf(other)) shouldBe null
    }

    @Test
    fun `empty catalog preserves known status and later refresh clears old updates`() {
        val pending = installed.copy(hasUpdate = true, store = original)
        ExtensionCatalog(emptyList()).status(pending, emptyList()) shouldBe pending
        val catalog = ExtensionCatalog(listOf(listing.copy(versionCode = installed.versionCode)))
        catalog.status(pending, emptyList()) shouldBe installed.copy(store = original)
        catalog.storeFor(installed, listOf(original)) shouldBe original
    }

    @Test
    fun `untrusted extensions stay unloaded and only see compatible updates`() {
        val untrusted = Extension.NotLoaded(
            name = installed.name,
            pkgName = installed.pkgName,
            versionName = installed.versionName,
            versionCode = installed.versionCode,
            isShared = false,
            contentWarning = ContentWarning.SAFE,
            signatures = installed.signatures,
            reason = Extension.NotLoaded.Reason.Untrusted("one"),
        )
        val updated = ExtensionCatalog(listOf(listing)).status(untrusted, listOf(mirror))
        updated shouldBe untrusted.copy(hasUpdate = true, store = mirror)
    }
}
