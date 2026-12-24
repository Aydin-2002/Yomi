package app.yomi

import eu.kanade.presentation.more.settings.screen.about.newerVersion
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test

class PrivateRulesTest {
    @Test
    fun updatesCompareNumericPartsAndPreventDowngrades() {
        newerVersion("v1.99.10-preview.123.1", "1.99.5") shouldBe true
        newerVersion("1.99.4", "1.99.5") shouldBe false
        newerVersion("v1.99.5-preview.111.1", "1.99.5") shouldBe false
        newerVersion("v2.0.0", "1.99.5") shouldBe true
        newerVersion("unexpected", "1.99.5") shouldBe false
    }

    private val book = PrivateBook("id", BackupManga(1, "/item"), emptyList())

    @Test
    fun defaultOnlyContainsUnassignedTitles() {
        val categorized = book.copy(groups = setOf("A", "B"))
        book.belongsTo(null) shouldBe true
        book.belongsTo("A") shouldBe false
        categorized.belongsTo(null) shouldBe false
        categorized.belongsTo("A") shouldBe true
        categorized.belongsTo("B") shouldBe true
        book.copy(archived = true).belongsTo(null) shouldBe false
    }

    @Test
    fun emptyDefaultFallsBackToFirstCategory() {
        val assigned = book.copy(groups = setOf("A"))
        val shelf = Shelf(listOf("A", "B"), listOf(assigned, book.copy(archived = true)))
        shelf.category(null) shouldBe "A"
        shelf.category("B") shouldBe "B"
        shelf.category("removed") shouldBe "A"
        shelf.copy(books = listOf(book)).category(null) shouldBe null
    }

    @Test
    fun oldShelfOpensWithoutArchiveMetadata() {
        val original = """{"books":[{"id":"id","manga":{"source":1,"url":"/item"},"originalCategories":[]}]}"""
        val saved = Json.decodeFromString<Shelf>(original).books.single()
        saved.archives.isEmpty() shouldBe true
        saved.info.isEmpty() shouldBe true
        saved.lastUpdate shouldBe 0L
    }

    @Test
    fun restoredArchiveRetainsPageOrderAndMetadataReferences() {
        val archived = book.copy(
            archives = setOf("/chapter"),
            info = mapOf("/chapter" to "metadata"),
            pages = mapOf("/chapter" to listOf("first", "second")),
        )
        val saved = Json.decodeFromString<PrivateBook>(Json.encodeToString(PrivateBook.serializer(), archived))
        saved.archives shouldBe archived.archives
        saved.info shouldBe archived.info
        saved.pages shouldBe archived.pages
    }
}
