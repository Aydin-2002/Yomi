package eu.kanade.tachiyomi.extension

import eu.kanade.tachiyomi.extension.model.Extension
import mihon.domain.extension.model.ExtensionStore

// Keep all stores and signing keys. The existing model decides which listing may update a package.
internal class ExtensionCatalog(val listings: List<Extension.Available>) {
    private val byPackage = listings.groupBy { it.pkgName }

    private fun candidates(extension: Extension.Installed) = byPackage[extension.pkgName].orEmpty()

    fun updateFor(extension: Extension.Installed) = extension.findUpdate(candidates(extension))

    fun storeFor(extension: Extension.Installed, stores: List<ExtensionStore>): ExtensionStore? {
        val options = candidates(extension)
        var fallback: ExtensionStore? = null
        for (store in stores) {
            if (store.signingKey !in extension.signatures) continue
            if (fallback == null) fallback = store
            if (options.any { it.store.indexUrl == store.indexUrl }) return store
        }
        return fallback
    }

    fun status(extension: Extension.Loaded, stores: List<ExtensionStore>): Extension.Loaded {
        if (listings.isEmpty()) return extension
        val available = candidates(extension)
        val obsolete = extension.findListing(available) == null
        val update = extension.findUpdate(available) != null
        val store = if (stores.isEmpty()) extension.store else storeFor(extension, stores)
        if (extension.isObsolete == obsolete && extension.hasUpdate == update && extension.store == store) {
            return extension
        }
        return extension.copy(isObsolete = obsolete, hasUpdate = update, store = store)
    }

    fun status(extension: Extension.NotLoaded, stores: List<ExtensionStore>): Extension.NotLoaded {
        if (listings.isEmpty()) return extension
        val update = updateFor(extension) != null
        val store = if (stores.isEmpty()) extension.store else storeFor(extension, stores)
        if (extension.hasUpdate == update && extension.store == store) return extension
        return extension.copy(hasUpdate = update, store = store)
    }
}
