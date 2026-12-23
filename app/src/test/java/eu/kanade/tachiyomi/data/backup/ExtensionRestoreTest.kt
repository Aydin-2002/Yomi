package eu.kanade.tachiyomi.data.backup

import eu.kanade.tachiyomi.data.backup.models.SavedExtension
import eu.kanade.tachiyomi.data.backup.restore.missingExtensionReason
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import mihon.data.extension.model.NetworkExtensionStore
import mihon.data.extension.service.loadInlineIndex
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException

class ExtensionRestoreTest {
    private val cdn = "https://cdn.jsdelivr.net/gh/keiyoushi/extensions@repo/index.pb"
    private val raw = "https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.pb"
    private val item = NetworkExtensionStore.Extension(
        "Example",
        "test.example",
        NetworkExtensionStore.Resources("apk", "icon"),
        "1.4",
        1L,
        "1",
        NetworkExtensionStore.ContentWarning.SAFE,
        emptyList(),
    )
    private val index = NetworkExtensionStore(
        "Keiyoushi",
        "K",
        "key",
        NetworkExtensionStore.Contact("example", null),
        NetworkExtensionStore.ExtensionList(listOf(item)),
        null,
    )

    @Test
    fun retriesSameRepositoryWhenCdnIsDown() {
        val calls = mutableListOf<String>()
        val result = runBlocking {
            loadInlineIndex(index.toExtensionStore(cdn)) {
                calls.add(it)
                if (it == cdn) throw IOException("Connection refused")
                index
            }
        }
        calls shouldBe listOf(cdn, raw)
        result.extensions shouldBe listOf(item)
    }

    @Test
    fun rejectsWrongKeyOnAlternateRoute() {
        assertThrows<SecurityException> {
            runBlocking {
                loadInlineIndex(index.toExtensionStore(cdn)) {
                    if (it == cdn) throw IOException()
                    index.copy(signingKey = "other")
                }
            }
        }
    }

    @Test
    fun cancellationAndUnrelatedStoresNeverSwitchHosts() {
        val calls = mutableListOf<String>()
        assertThrows<CancellationException> {
            runBlocking {
                loadInlineIndex(index.toExtensionStore(cdn)) {
                    calls.add(it)
                    throw CancellationException()
                }
            }
        }
        val other = "https://example.org/index.pb"
        assertThrows<IOException> {
            runBlocking {
                loadInlineIndex(index.toExtensionStore(other)) {
                    calls.add(it)
                    throw IOException()
                }
            }
        }
        calls shouldBe listOf(cdn, other)
    }

    @Test
    fun oneStoreOutageDoesNotProduceOneHundredSignatureErrors() {
        val inventory = List(100) { SavedExtension("example.$it", listOf("key")) }
        inventory.mapNotNull { missingExtensionReason(it, false, setOf("key"), true) }.size shouldBe 0
        missingExtensionReason(inventory.first(), false, emptySet(), true) shouldBe
            "Package not listed in restored stores"
        missingExtensionReason(inventory.first(), true, emptySet(), true) shouldBe
            "Package signing key differs from backup"
    }
}
