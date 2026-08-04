package tech.xvanturing.freeproxy.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import tech.xvanturing.freeproxy.R
import tech.xvanturing.freeproxy.data.model.DnsMode
import tech.xvanturing.freeproxy.data.model.ProxyProfile
import tech.xvanturing.freeproxy.data.model.ProxyType
import tech.xvanturing.freeproxy.ui.components.SectionTitle
import tech.xvanturing.freeproxy.ui.components.isWideLayout
import tech.xvanturing.freeproxy.ui.theme.ConnectedGreen
import tech.xvanturing.freeproxy.vpn.proxy.ProxyTestResult
import tech.xvanturing.freeproxy.vpn.proxy.ProxyTester
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileEditorDialog(
    initial: ProxyProfile,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (ProxyProfile) -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var type by remember { mutableStateOf(initial.type) }
    var host by remember { mutableStateOf(initial.host) }
    var port by remember { mutableStateOf(initial.port.toString()) }
    var username by remember { mutableStateOf(initial.username) }
    var password by remember { mutableStateOf(initial.password) }
    var udpOverSocks by remember { mutableStateOf(initial.udpOverSocks) }
    var dnsMode by remember { mutableStateOf(initial.dnsMode) }
    var passwordVisible by remember { mutableStateOf(false) }
    var validate by remember { mutableStateOf(false) }
    var testState by remember { mutableStateOf<TestState>(TestState.Idle) }

    val scope = rememberCoroutineScope()
    val portNumber = port.toIntOrNull()
    val nameError = validate && name.isBlank()
    val hostError = validate && host.isBlank()
    val portError = validate && (portNumber == null || portNumber !in 1..65535)

    fun currentProfile(): ProxyProfile = initial.copy(
        name = name.trim(),
        type = type,
        host = host.trim(),
        port = portNumber ?: 0,
        username = username.trim(),
        password = password,
        udpOverSocks = udpOverSocks,
        dnsMode = dnsMode,
    )

    val wide = isWideLayout()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        // 大屏上全屏铺满会显得空旷，收成居中卡片更接近平板的对话框习惯
        Surface(
            modifier = if (wide) {
                Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxHeight(0.92f)
            } else {
                Modifier.fillMaxSize()
            },
            shape = if (wide) RoundedCornerShape(28.dp) else RectangleShape,
        ) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = {
                            Text(
                                stringResource(
                                    if (isNew) R.string.profile_add else R.string.profile_edit,
                                ),
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = onDismiss) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.cancel),
                                )
                            }
                        },
                        actions = {
                            TextButton(
                                onClick = {
                                    validate = true
                                    val validPort = port.toIntOrNull()
                                    if (name.isNotBlank() &&
                                        host.isNotBlank() &&
                                        validPort != null &&
                                        validPort in 1..65535
                                    ) {
                                        onSave(currentProfile())
                                    }
                                },
                            ) {
                                Text(stringResource(R.string.save))
                            }
                        },
                    )
                },
            ) { padding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(padding)
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(stringResource(R.string.profile_name)) },
                        singleLine = true,
                        isError = nameError,
                        supportingText = if (nameError) {
                            { Text(stringResource(R.string.error_name_required)) }
                        } else {
                            null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    SectionTitle(stringResource(R.string.profile_type))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProxyType.entries.forEach { candidate ->
                            FilterChip(
                                selected = type == candidate,
                                onClick = {
                                    // 端口还停在上一个协议的默认值时，顺手换成新协议的常用端口
                                    if (port == defaultPortFor(type).toString()) {
                                        port = defaultPortFor(candidate).toString()
                                    }
                                    type = candidate
                                },
                                label = { Text(candidate.displayName) },
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            value = host,
                            onValueChange = { host = it },
                            label = { Text(stringResource(R.string.profile_host)) },
                            singleLine = true,
                            isError = hostError,
                            supportingText = if (hostError) {
                                { Text(stringResource(R.string.error_host_required)) }
                            } else {
                                null
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier.weight(2f),
                        )
                        OutlinedTextField(
                            value = port,
                            onValueChange = { input ->
                                port = input.filter { it.isDigit() }.take(5)
                            },
                            label = { Text(stringResource(R.string.profile_port)) },
                            singleLine = true,
                            isError = portError,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (portError) {
                        Text(
                            text = stringResource(R.string.error_port_invalid),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    SectionTitle(stringResource(R.string.profile_auth))
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text(stringResource(R.string.profile_username)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(stringResource(R.string.profile_password)) },
                        singleLine = true,
                        visualTransformation = if (passwordVisible) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(
                                    imageVector = if (passwordVisible) {
                                        Icons.Rounded.VisibilityOff
                                    } else {
                                        Icons.Rounded.Visibility
                                    },
                                    contentDescription = null,
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (type == ProxyType.SOCKS5) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.profile_udp),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                Text(
                                    text = stringResource(R.string.profile_udp_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Switch(checked = udpOverSocks, onCheckedChange = { udpOverSocks = it })
                        }
                    }

                    SectionTitle(stringResource(R.string.profile_dns_mode))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DnsMode.entries.forEach { candidate ->
                            FilterChip(
                                selected = dnsMode == candidate,
                                onClick = { dnsMode = candidate },
                                label = { Text(stringResource(candidate.labelRes)) },
                            )
                        }
                    }
                    Text(
                        text = stringResource(dnsMode.descriptionRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                testState = TestState.Running
                                testState = when (val result = ProxyTester.test(currentProfile())) {
                                    is ProxyTestResult.Success -> TestState.Passed(result.elapsedMillis)
                                    is ProxyTestResult.Failure -> TestState.Failed(result.reason)
                                }
                            }
                        },
                        enabled = testState != TestState.Running,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (testState == TestState.Running) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.profile_test_running))
                        } else {
                            Text(stringResource(R.string.profile_test))
                        }
                    }

                    when (val state = testState) {
                        is TestState.Passed -> Text(
                            text = stringResource(R.string.profile_test_success, state.elapsedMillis),
                            style = MaterialTheme.typography.bodySmall,
                            color = ConnectedGreen,
                        )

                        is TestState.Failed -> Text(
                            text = state.reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )

                        else -> Unit
                    }

                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

private fun defaultPortFor(type: ProxyType): Int = when (type) {
    ProxyType.SOCKS5 -> 1080
    ProxyType.HTTP -> 8080
}

/** 连通性检测的界面状态。 */
private sealed interface TestState {
    data object Idle : TestState
    data object Running : TestState
    data class Passed(val elapsedMillis: Long) : TestState
    data class Failed(val reason: String) : TestState
}

private val DnsMode.labelRes: Int
    get() = when (this) {
        DnsMode.PROXY -> R.string.dns_mode_proxy
        DnsMode.DIRECT -> R.string.dns_mode_direct
    }

private val DnsMode.descriptionRes: Int
    get() = when (this) {
        DnsMode.PROXY -> R.string.dns_mode_proxy_desc
        DnsMode.DIRECT -> R.string.dns_mode_direct_desc
    }
