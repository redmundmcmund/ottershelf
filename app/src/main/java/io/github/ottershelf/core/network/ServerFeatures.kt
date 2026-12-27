package io.github.ottershelf.core.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.github.ottershelf.core.model.AppInfo

/**
 * What the signed-in account's server says it supports (`GET app-info`: its version and `features`,
 * packages/types app-info.ts SERVER_FEATURES), asked once per account and process. Until the answer
 * comes, and after a failed ask, nothing is supported: every feature here falls back to what older
 * servers do. A failed ask is tried again the next time [load] is called.
 */
class ServerFeatures(
    private val accountKey: () -> String,
    private val fetch: suspend () -> AppInfo,
) {
    private data class Known(val account: String, val info: AppInfo)

    private val lock = Mutex()

    @Volatile
    private var known: Known? = null

    private val _features = MutableStateFlow<Set<String>>(emptySet())

    /** The current account's features; empty until known. */
    val features: StateFlow<Set<String>> = _features.asStateFlow()

    /** Whether the current account's server is known to support [feature]. */
    fun has(feature: String): Boolean = feature in current()?.info?.features.orEmpty()

    /** The current account's app-info, from memory or the server; null if it can't be had now. */
    suspend fun info(): AppInfo? {
        current()?.let { return it.info }
        return lock.withLock {
            current()?.let { return@withLock it.info }
            val account = accountKey()
            val info = try {
                fetch()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@withLock null
            }
            // Signed out or switched account meanwhile: the answer isn't this account's.
            if (accountKey() != account) return@withLock null
            known = Known(account, info)
            _features.value = info.features.toSet()
            info
        }
    }

    /** The current account's features, asking the server if they aren't known yet (empty on failure). */
    suspend fun load(): Set<String> = info()?.features?.toSet().orEmpty()

    /** Signed out or switched account: forget the answer. */
    fun reset() {
        known = null
        _features.value = emptySet()
    }

    private fun current(): Known? {
        val k = known ?: return null
        if (k.account == accountKey()) return k
        // Another account now: its server may differ.
        _features.value = emptySet()
        return null
    }

    companion object {
        /** Half-star personal ratings (`ratingExact`, PERSONAL_RATING_VALUES). 3.12. */
        const val HALF_STAR_RATINGS = "half-star-ratings"

        /** `PATCH books/:id/personal-rating`, open to every reader of the book. 3.12. */
        const val PERSONAL_BOOK_RATING = "personal-book-rating"

        /** Linked editions folded into one card (`collapseLinked`), and the editions' details. 3.10. */
        const val BOOK_EDITIONS = "book-editions"

        /** A grab's `holdForReview`. */
        const val REQUEST_REVIEW_HOLD = "book-request-review-hold"
    }
}
