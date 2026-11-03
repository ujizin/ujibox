package io.ujibox.app.ui.branches

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import io.ujibox.app.data.AppDetail
import io.ujibox.app.data.BranchGroup
import io.ujibox.app.data.Install
import io.ujibox.app.resources.Res
import io.ujibox.app.resources.action_back
import io.ujibox.app.resources.action_clear_selection
import io.ujibox.app.resources.action_delete
import io.ujibox.app.resources.app_gone
import io.ujibox.app.resources.ic_back
import io.ujibox.app.resources.ic_clear
import io.ujibox.app.resources.ic_delete
import io.ujibox.app.resources.search_no_results
import io.ujibox.app.resources.selected_count
import io.ujibox.app.ui.Badges
import io.ujibox.app.ui.CenteredMessage
import io.ujibox.app.ui.ConfirmDelete
import io.ujibox.app.ui.DeleteMessageEffect
import io.ujibox.app.ui.InstallIconButton
import io.ujibox.app.ui.InstallMessageEffect
import io.ujibox.app.ui.IosWarning
import io.ujibox.app.ui.Loading
import io.ujibox.app.ui.SearchField
import io.ujibox.app.ui.SyncProblem
import io.ujibox.app.ui.WatchIndex
import io.ujibox.app.ui.ago
import io.ujibox.app.ui.formatSize
import io.ujibox.app.ui.versionLabel
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BranchesScreen(model: BranchesModel, onBack: () -> Unit, onOpenBuild: (String) -> Unit) {
    WatchIndex(onResume = { model.eventSink(BranchesEvent.Refresh) }, onTick = { model.eventSink(BranchesEvent.CheckIndex) })
    val snackbar = remember { SnackbarHostState() }
    InstallMessageEffect(model.message, snackbar) { model.eventSink(BranchesEvent.DismissMessage) }
    DeleteMessageEffect(model.deleteMessage, snackbar) { model.eventSink(BranchesEvent.DismissDeleteMessage) }
    val selecting = model.selected.isNotEmpty()
    var confirm by remember { mutableStateOf(false) }
    // Back clears the selection before it leaves the screen.
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = selecting,
        onBackCompleted = { model.eventSink(BranchesEvent.ClearSelection) },
    )
    Scaffold(
        topBar = {
            if (selecting) {
                TopAppBar(
                    title = { Text(stringResource(Res.string.selected_count, model.selected.size)) },
                    navigationIcon = {
                        IconButton(onClick = { model.eventSink(BranchesEvent.ClearSelection) }) {
                            Icon(painterResource(Res.drawable.ic_clear), stringResource(Res.string.action_clear_selection))
                        }
                    },
                    actions = {
                        IconButton(onClick = { confirm = true }) {
                            Icon(painterResource(Res.drawable.ic_delete), stringResource(Res.string.action_delete))
                        }
                    },
                )
            } else {
                TopAppBar(
                    title = { Text(model.app?.name.orEmpty()) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(painterResource(Res.drawable.ic_back), stringResource(Res.string.action_back))
                        }
                    },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            SyncProblem(model.state, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            val app = model.app
            if (model.hasBuilds) {
                SearchField(
                    query = model.query,
                    onQueryChange = { model.eventSink(BranchesEvent.Search(it)) },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            when {
                !model.loaded -> Loading()
                app == null -> CenteredMessage(stringResource(Res.string.app_gone))
                model.hasBuilds && app.branches.isEmpty() ->
                    CenteredMessage(stringResource(Res.string.search_no_results, model.query.trim()))
                else -> BuildList(app, model, onOpenBuild)
            }
        }
    }
    if (confirm && selecting) {
        ConfirmDelete(
            count = model.selected.size,
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                model.eventSink(BranchesEvent.DeleteSelected)
            },
        )
    }
}

/**
 * Long press selects a build, or all builds of a branch. While a build is
 * selected, a tap changes the selection instead of opening the build.
 */
@Composable
private fun BuildList(app: AppDetail, model: BranchesModel, onOpenBuild: (String) -> Unit) {
    val commands = app.branches.any { branch -> branch.builds.any { it.install is Install.Command } }
    val selecting = model.selected.isNotEmpty()
    LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
        if (commands) {
            item(key = "ios-warning") { IosWarning(Modifier.padding(16.dp)) }
        }
        app.branches.forEach { branch ->
            stickyHeader(key = "branch:" + branch.name) {
                BranchHeader(branch, model)
            }
            items(branch.builds, key = { it.id }) { build ->
                val selected = build.id in model.selected
                val toggle = { model.eventSink(BranchesEvent.ToggleBuild(build.id)) }
                ListItem(
                    headlineContent = { Text(versionLabel(build)) },
                    supportingContent = {
                        Column {
                            Text(listOf(build.shortSha, ago(build.createdAt), formatSize(build.size)).filter { it.isNotEmpty() }.joinToString(" · "))
                            Badges(build)
                        }
                    },
                    leadingContent = if (selecting) {
                        { Checkbox(checked = selected, onCheckedChange = { toggle() }) }
                    } else {
                        null
                    },
                    trailingContent = {
                        InstallIconButton(build, installing = model.installing == build.id) {
                            model.eventSink(BranchesEvent.Install(build))
                        }
                    },
                    colors = if (selected) {
                        ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                    } else {
                        ListItemDefaults.colors()
                    },
                    modifier = Modifier.combinedClickable(
                        onClick = { if (selecting) toggle() else onOpenBuild(build.id) },
                        onLongClick = toggle,
                    ),
                )
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun BranchHeader(branch: BranchGroup, model: BranchesModel) {
    val selecting = model.selected.isNotEmpty()
    val count = branch.builds.count { it.id in model.selected }
    val toggle = { model.eventSink(BranchesEvent.ToggleBranch(branch.name)) }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().combinedClickable(
            onClick = { if (selecting) toggle() },
            onLongClick = toggle,
        ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (selecting) {
                TriStateCheckbox(
                    state = when (count) {
                        0 -> ToggleableState.Off
                        branch.builds.size -> ToggleableState.On
                        else -> ToggleableState.Indeterminate
                    },
                    onClick = toggle,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
            Text(
                branch.name,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}
