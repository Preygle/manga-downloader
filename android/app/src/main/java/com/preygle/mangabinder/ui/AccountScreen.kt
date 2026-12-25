package com.preygle.mangabinder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.preygle.mangabinder.account.AccountException
import com.preygle.mangabinder.account.SyncManager
import com.preygle.mangabinder.account.SyncState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountScreen(sync: SyncManager, onBack: () -> Unit) {
    val state by sync.state.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Account") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val username = state.username
            if (username != null) SignedIn(sync, state, username) else SignInForm(sync, state)
        }
    }
}

@Composable
private fun SignedIn(sync: SyncManager, state: SyncState, username: String) {
    val scope = rememberCoroutineScope()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.lastSync) { while (true) { now = System.currentTimeMillis(); delay(10_000) } }

    Text(username, style = MaterialTheme.typography.headlineSmall)
    Text(
        when {
            state.syncing -> "Syncing…"
            state.error != null -> state.error
            state.lastSync == 0L -> "Not synced yet"
            else -> "Synced ${ago(now - state.lastSync)}"
        },
        color = if (state.error != null && !state.syncing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { sync.syncNow() }, enabled = !state.syncing) { Text("Sync now") }
        OutlinedButton(onClick = { scope.launch { sync.signOut() } }) { Text("Sign out") }
    }
    Note("Your library and reading progress stay the same on every device signed in to this account. " +
        "Downloads and settings stay on each device. Signing out keeps everything on this phone.")
}

@Composable
private fun SignInForm(sync: SyncManager, state: SyncState) {
    val scope = rememberCoroutineScope()
    var create by rememberSaveable { mutableStateOf(false) }
    var username by rememberSaveable { mutableStateOf("") }
    // Passwords aren't kept in saved state, which Android may write to disk
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    fun attempt(action: suspend () -> Unit) {
        busy = true; error = null; notice = null
        scope.launch {
            runCatching { action() }.onFailure {
                error = if (it is AccountException) it.message else "Can't reach the sign-in service. Check your connection."
            }
            busy = false
        }
    }
    fun submit() {
        if (create && password != confirm) error = "The passwords don't match."
        else attempt { sync.signIn(username, password, create) }
    }
    val ready = !busy && username.isNotBlank() && password.length >= 6

    Text("Sync across your devices", style = MaterialTheme.typography.titleLarge)
    Note("Sign in to keep your library and reading progress the same on your phone and PC.")
    TabRow(selectedTabIndex = if (create) 1 else 0) {
        Tab(!create, onClick = { create = false; error = null }, text = { Text("Sign in") })
        Tab(create, onClick = { create = true; error = null }, text = { Text("Create account") })
    }
    OutlinedTextField(
        username, { username = it },
        label = { Text("Username") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, false, KeyboardType.Email, ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
    )
    PasswordField("Password", password, { password = it }, show, { show = !show }, if (create) ImeAction.Next else ImeAction.Done) { if (ready) submit() }
    if (create) PasswordField("Confirm password", confirm, { confirm = it }, show, { show = !show }, ImeAction.Done) { if (ready) submit() }
    (error ?: state.error)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    notice?.let { Text(it) }
    Button(onClick = ::submit, enabled = ready, modifier = Modifier.fillMaxWidth()) {
        Text(if (busy) "Please wait…" else if (create) "Create account" else "Sign in")
    }
    if (!create && "@" in username) {
        TextButton(
            enabled = !busy,
            onClick = { attempt { sync.sendPasswordReset(username); notice = "Password reset email sent to ${username.trim()}." } },
        ) { Text("Forgot password?") }
    }
    Note("Tip: use your email address as the username if you want to be able to reset a forgotten password.")
}

@Composable
private fun PasswordField(
    label: String, value: String, onChange: (String) -> Unit, show: Boolean, onToggleShow: () -> Unit, action: ImeAction, onDone: () -> Unit,
) {
    OutlinedTextField(
        value, onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = onToggleShow) {
                Icon(if (show) Icons.Default.VisibilityOff else Icons.Default.Visibility, if (show) "Hide password" else "Show password")
            }
        },
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, false, KeyboardType.Password, action),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun ago(ms: Long): String = when {
    ms < 10_000 -> "just now"
    ms < 60_000 -> "${ms / 1000}s ago"
    ms < 3_600_000 -> "${ms / 60_000} min ago"
    else -> "${ms / 3_600_000} h ago"
}
