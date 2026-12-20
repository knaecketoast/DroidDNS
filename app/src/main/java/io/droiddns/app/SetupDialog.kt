package io.droiddns.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun SetupDialog(
    onDismiss: () -> Unit,
    onSave: suspend (username: String, password: String) -> Boolean
) {
    // Keep edits out of saved instance state, even across a configuration change.
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val validName = CredentialPolicy.validName(username)
    val validPassword = CredentialPolicy.validPassword(password)
    val matches = password == confirmation && confirmation.isNotEmpty()

    fun close() {
        username = ""
        password = ""
        confirmation = ""
        onDismiss()
    }

    Dialog(
        onDismissRequest = { if (!saving) close() },
        properties = DialogProperties(
            securePolicy = SecureFlagPolicy.SecureOn,
            dismissOnBackPress = !saving,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val focus = LocalFocusManager.current
        fun submit() {
            if (saving) return
            submitted = true
            failed = false
            if (!validName || !validPassword || !matches) return
            saving = true
            focus.clearFocus()
            scope.launch {
                val saved = try {
                    onSave(username, password)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                if (saved) {
                    close()
                } else {
                    failed = true
                    saving = false
                }
            }
        }

        Box(
            Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge
            ) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(appString(R.string.setup_title), style = MaterialTheme.typography.titleLarge)
                    Text(appString(R.string.setup_intro), style = MaterialTheme.typography.bodyMedium)
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it; failed = false },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !saving,
                        singleLine = true,
                        label = { Text(appString(R.string.setup_name)) },
                        supportingText = { Text(appString(R.string.setup_name_rule)) },
                        isError = submitted && !validName,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Next
                        )
                    )
                    val secretOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; failed = false },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !saving,
                        singleLine = true,
                        label = { Text(appString(R.string.setup_password)) },
                        supportingText = { Text(appString(R.string.setup_password_rule)) },
                        isError = submitted && !validPassword,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = secretOptions
                    )
                    OutlinedTextField(
                        value = confirmation,
                        onValueChange = { confirmation = it; failed = false },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !saving,
                        singleLine = true,
                        label = { Text(appString(R.string.setup_confirmation)) },
                        isError = submitted && !matches,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = secretOptions.copy(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() })
                    )
                    val error = when {
                        failed -> R.string.setup_failed
                        submitted && !validName -> R.string.setup_invalid_name
                        submitted && !validPassword -> R.string.setup_invalid_password
                        submitted && !matches -> R.string.setup_mismatch
                        else -> null
                    }
                    if (error != null) {
                        Text(appString(error), color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { if (!saving) close() }, enabled = !saving) {
                            Text(appString(R.string.setup_cancel))
                        }
                        Button(onClick = { submit() }, enabled = !saving) {
                            Text(appString(if (saving) R.string.setup_saving else R.string.setup_save))
                        }
                    }
                }
            }
        }
    }
}
