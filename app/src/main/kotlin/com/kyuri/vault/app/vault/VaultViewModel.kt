package com.kyuri.vault.app.vault

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kyuri.vault.VaultResult
import com.kyuri.vault.app.messages.UserMessages
import com.kyuri.vault.entries.EntryQuery
import com.kyuri.vault.entries.EntryRepository
import com.kyuri.vault.entries.EntrySummary
import com.kyuri.vault.entries.EntryType
import com.kyuri.vault.session.LockReason
import com.kyuri.vault.session.VaultSession
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val KEY_SEARCH = "vault.search"
private const val KEY_TYPE = "vault.type"

/**
 * State and glue of the Vault screen (design D9). The SDK owns every rule (search, filter, ordering, the failure to
 * read); this class owns the query the user typed and turns the observed list into one [VaultContent].
 *
 * Query. The search text and the type filter are not secrets, so they live in [SavedStateHandle]: they survive the
 * process being recreated in the background. A lock removes the screen from the back stack, which drops its saved
 * state, so after an unlock the search starts empty.
 *
 * Empty vault versus no results. The SDK returns only what matches, so an empty answer to a non-default query is
 * not enough to tell the two apart. Only in that case the unfiltered list is observed too, and the screen shows
 * "no results" when it has entries and the empty-vault state when it has none. A `Failure` is never turned into an
 * empty list: the content becomes [VaultContent.ReadFailed].
 *
 * The text is written to the state synchronously, so the text field never lags behind the keys.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
internal class VaultViewModel @Inject constructor(
    private val session: VaultSession,
    private val entries: EntryRepository,
    private val userMessages: UserMessages,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val query = MutableStateFlow(restoreQuery())
    private val _state = MutableStateFlow(VaultUiState(searchText = query.value.text, typeFilter = query.value.type))
    val state: StateFlow<VaultUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            query.flatMapLatest(::observe).collect { content -> _state.update { it.copy(content = content) } }
        }
        viewModelScope.launch {
            userMessages.pending.collect { message -> _state.update { it.copy(message = message) } }
        }
    }

    /** The search box changed. IME input does not reach `onUserInteraction`, so it is forwarded here. */
    fun onSearchChange(text: String) {
        session.onUserInteraction()
        setQuery(text, query.value.type)
    }

    /** A chip of the filter row was selected; `null` is "Todos" ("All"). */
    fun onTypeSelected(type: EntryType?) {
        setQuery(query.value.text, type)
    }

    /** "Limpiar filtros": back to an empty search and "Todos". */
    fun onClearFilters() {
        setQuery("", null)
    }

    /** The screen showed the pending notice. */
    fun onMessageShown() {
        _state.value.message?.let(userMessages::consume)
    }

    fun onLock() = session.lock(LockReason.MANUAL)

    private fun setQuery(text: String, type: EntryType?) {
        savedStateHandle[KEY_SEARCH] = text
        savedStateHandle[KEY_TYPE] = type?.name
        query.value = EntryQuery(text = text, type = type)
        _state.update { it.copy(searchText = text, typeFilter = type) }
    }

    private fun restoreQuery(): EntryQuery {
        val text = savedStateHandle.get<String>(KEY_SEARCH).orEmpty()
        val typeName = savedStateHandle.get<String>(KEY_TYPE)
        return EntryQuery(text = text, type = EntryType.entries.firstOrNull { it.name == typeName })
    }

    private fun observe(query: EntryQuery): Flow<VaultContent> =
        if (query == EntryQuery()) {
            entries.observeSummaries(query).map { it.toContent(whenEmpty = VaultContent.EmptyVault) }
        } else {
            entries.observeSummaries(query).transformLatest { result ->
                when {
                    result is VaultResult.Success && result.value.isEmpty() ->
                        // Nothing matches: tell "no results" from "no entries" with the unfiltered list.
                        emitAll(
                            entries.observeSummaries(EntryQuery()).map { all ->
                                all.toContent(VaultContent.EmptyVault, whenNotEmpty = VaultContent.NoResults)
                            },
                        )
                    else -> emit(result.toContent(whenEmpty = VaultContent.NoResults))
                }
            }
        }

    private fun VaultResult<List<EntrySummary>>.toContent(
        whenEmpty: VaultContent,
        whenNotEmpty: VaultContent? = null,
    ): VaultContent = when (this) {
        is VaultResult.Failure -> VaultContent.ReadFailed
        is VaultResult.Success -> when {
            value.isEmpty() -> whenEmpty
            else -> whenNotEmpty ?: VaultContent.Entries(value)
        }
    }
}
