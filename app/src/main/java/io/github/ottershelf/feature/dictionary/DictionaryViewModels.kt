package io.github.ottershelf.feature.dictionary

import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

@Immutable
data class DictionariesUiState(
    val installed: List<InstalledDictionary> = emptyList(),
    /** Downloads and imports under way or failed, in the order they started. */
    val tasks: List<DictionaryTask> = emptyList(),
    val onlineLookup: Boolean = true,
)

/** Settings > Dictionaries: what is on the phone, what is being added, and Look up online. */
class DictionariesViewModel(private val dictionaries: Dictionaries) : ViewModel() {

    val state: StateFlow<DictionariesUiState> = combine(dictionaries.installed, dictionaries.tasks, dictionaries.onlineLookup) { installed, tasks, online ->
        DictionariesUiState(installed, tasks.values.toList(), online)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DictionariesUiState(onlineLookup = dictionaries.onlineLookup.value))

    fun setOnlineLookup(on: Boolean) = dictionaries.setOnlineLookup(on)

    fun import(uris: List<Uri>) = dictionaries.import(uris)

    fun delete(id: String) = dictionaries.delete(id)

    /** Cancels a task under way, or dismisses a failed one. */
    fun cancel(key: String) = dictionaries.cancel(key)
}

/** One dictionary to download, as the catalog lists it. */
@Immutable
data class CatalogRow(
    val item: CatalogItem,
    val title: String,
    val installed: Boolean,
    val task: DictionaryTask?,
)

@Immutable
data class CatalogUiState(
    val source: DictionarySource,
    val query: String = "",
    /** Null while loading. */
    val rows: List<CatalogRow>? = null,
    val failed: Boolean = false,
)

/** The dictionaries one source offers, filtered by language name ([query]). */
class DictionaryCatalogViewModel(
    private val dictionaries: Dictionaries,
    private val source: DictionarySource,
    private val locale: Locale = Locale.getDefault(),
) : ViewModel() {

    private val items = MutableStateFlow<List<Pair<CatalogItem, String>>?>(null)
    private val failed = MutableStateFlow(false)
    private val query = MutableStateFlow("")

    val state: StateFlow<CatalogUiState> = combine(items, failed, query, dictionaries.installed, dictionaries.tasks) { items, failed, query, installed, tasks ->
        val keys = installed.mapNotNullTo(HashSet()) { it.key }
        val q = query.trim()
        CatalogUiState(
            source = source,
            query = query,
            rows = items
                ?.filter { (item, title) -> q.isEmpty() || title.contains(q, ignoreCase = true) || item.key.contains(q, ignoreCase = true) }
                ?.map { (item, title) -> CatalogRow(item, title, item.key in keys, tasks[item.key]) },
            failed = failed,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CatalogUiState(source))

    init {
        load()
    }

    fun load() {
        failed.value = false
        viewModelScope.launch {
            try {
                items.value = dictionaries.catalog(source)
                    .map { it to Catalogs.title(it, locale) }
                    .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.second })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed.value = true
            }
        }
    }

    fun setQuery(text: String) {
        query.value = text
    }

    fun download(row: CatalogRow) {
        if (row.task?.state is DictionaryTask.State.Failed) dictionaries.cancel(row.item.key)
        dictionaries.download(row.item, row.title)
    }

    fun cancel(key: String) = dictionaries.cancel(key)
}
