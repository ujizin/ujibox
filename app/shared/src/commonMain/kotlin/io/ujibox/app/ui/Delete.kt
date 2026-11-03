package io.ujibox.app.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import io.ujibox.app.data.BuildRepository
import io.ujibox.app.resources.Res
import io.ujibox.app.resources.action_cancel
import io.ujibox.app.resources.action_delete
import io.ujibox.app.resources.builds
import io.ujibox.app.resources.delete_body
import io.ujibox.app.resources.delete_done
import io.ujibox.app.resources.delete_failed
import io.ujibox.app.resources.delete_title
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The result of a delete of [count] builds. [error] is null when it worked. */
data class DeleteMessage(val count: Int, val error: String?)

/** Runs [delete], which returns how many builds it deleted, and reports the result. */
suspend fun reportDelete(count: Int, delete: suspend () -> Int): DeleteMessage =
    try {
        DeleteMessage(delete(), null)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        DeleteMessage(count, e.message ?: e.toString())
    }

/** Deletes [ids] and reports the result. */
suspend fun BuildRepository.deleteReported(ids: Set<String>): DeleteMessage =
    reportDelete(ids.size) {
        delete(ids)
        ids.size
    }

@Composable
fun ConfirmDelete(count: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val label = pluralStringResource(Res.plurals.builds, count, count)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.delete_title, label)) },
        text = { Text(stringResource(Res.string.delete_body)) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(Res.string.action_delete)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) }
        },
    )
}

@Composable
fun DeleteMessageEffect(message: DeleteMessage?, snackbar: SnackbarHostState, onShown: () -> Unit) {
    LaunchedEffect(message) {
        if (message == null) return@LaunchedEffect
        val label = getPluralString(Res.plurals.builds, message.count, message.count)
        val text = when (val error = message.error) {
            null -> getString(Res.string.delete_done, label)
            else -> getString(Res.string.delete_failed, label, error)
        }
        snackbar.showSnackbar(text)
        onShown()
    }
}
