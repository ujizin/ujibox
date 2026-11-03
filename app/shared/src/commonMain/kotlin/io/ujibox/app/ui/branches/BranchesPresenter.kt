package io.ujibox.app.ui.branches

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.ujibox.app.data.AppDetail
import io.ujibox.app.data.BuildItem
import io.ujibox.app.data.BuildRepository
import io.ujibox.app.data.SyncState
import io.ujibox.app.data.matching
import io.ujibox.app.install.InstallMessage
import io.ujibox.app.install.Installer
import io.ujibox.app.install.rememberInstallRunner
import io.ujibox.app.presenter.Presenter
import io.ujibox.app.presenter.collectLoaded
import io.ujibox.app.ui.DeleteMessage
import io.ujibox.app.ui.deleteReported
import kotlinx.coroutines.launch

data class BranchesModel(
    /** Null if the app is not in the index. */
    val app: AppDetail?,
    /** False when the app has no build, whatever the query. */
    val hasBuilds: Boolean,
    val query: String,
    /** False until the first read of the database. */
    val loaded: Boolean,
    val state: SyncState,
    val installing: String?,
    val message: InstallMessage?,
    val deleteMessage: DeleteMessage?,
    /** The ids of the selected builds. Only builds that the list shows can be selected. */
    val selected: Set<String>,
    val eventSink: (BranchesEvent) -> Unit,
)

sealed interface BranchesEvent {
    data object Refresh : BranchesEvent

    data object CheckIndex : BranchesEvent

    data class Install(val build: BuildItem) : BranchesEvent

    data object DismissMessage : BranchesEvent

    data class Search(val query: String) : BranchesEvent

    data class ToggleBuild(val id: String) : BranchesEvent

    /** Selects the builds of a branch that the list shows, or clears them if all are selected. */
    data class ToggleBranch(val name: String) : BranchesEvent

    data object ClearSelection : BranchesEvent

    data object DeleteSelected : BranchesEvent

    data object DismissDeleteMessage : BranchesEvent
}


/** The builds of one app, grouped by branch. */
@AssistedInject
class BranchesPresenter(
    @Assisted private val appId: String,
    private val repository: BuildRepository,
    private val installer: Installer,
) : Presenter<BranchesModel> {
    @Composable
    override fun present(): BranchesModel {
        val app by collectLoaded(appId) { repository.app(appId) }
        val state by repository.state.collectAsState()
        val runner = rememberInstallRunner(installer, repository)
        var query by remember { mutableStateOf("") }
        var deleteMessage by remember { mutableStateOf<DeleteMessage?>(null) }
        var selection by remember { mutableStateOf(emptySet<String>()) }
        val scope = rememberCoroutineScope()
        val detail = app?.value
        val shown = detail?.matching(query)
        // A build that a refresh removed, or that the search hides, is not selected.
        val selected = selection.intersect(shown?.branches.orEmpty().flatMap { b -> b.builds.map { it.id } }.toSet())
        return BranchesModel(
            app = shown,
            hasBuilds = detail?.branches?.any { it.builds.isNotEmpty() } == true,
            query = query,
            loaded = app != null,
            state = state,
            installing = runner.installing,
            message = runner.message,
            deleteMessage = deleteMessage,
            selected = selected,
        ) { event ->
            when (event) {
                BranchesEvent.Refresh -> scope.launch { repository.refresh() }
                BranchesEvent.CheckIndex -> scope.launch { repository.refreshIfChanged() }
                is BranchesEvent.Install -> runner.install(event.build)
                BranchesEvent.DismissMessage -> runner.dismiss()
                is BranchesEvent.Search -> query = event.query
                is BranchesEvent.ToggleBuild ->
                    selection = if (event.id in selected) selected - event.id else selected + event.id
                is BranchesEvent.ToggleBranch -> {
                    val ids = shown?.branches?.firstOrNull { it.name == event.name }?.builds?.map { it.id }.orEmpty()
                    selection = if (selected.containsAll(ids)) selected - ids.toSet() else selected + ids
                }
                BranchesEvent.ClearSelection -> selection = emptySet()
                BranchesEvent.DeleteSelected -> {
                    selection = emptySet()
                    if (selected.isNotEmpty()) scope.launch { deleteMessage = repository.deleteReported(selected) }
                }
                BranchesEvent.DismissDeleteMessage -> deleteMessage = null
            }
        }
    }

    @AssistedFactory
    fun interface Factory {
        fun create(appId: String): BranchesPresenter
    }
}
