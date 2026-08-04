package tech.xvanturing.freeproxy.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import tech.xvanturing.freeproxy.AppContainer
import tech.xvanturing.freeproxy.data.ProxyRepository
import tech.xvanturing.freeproxy.data.model.AppSettings
import tech.xvanturing.freeproxy.data.model.ProxyProfile
import tech.xvanturing.freeproxy.data.model.ThemeMode
import tech.xvanturing.freeproxy.vpn.VpnStateHolder
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(private val repository: ProxyRepository) : ViewModel() {

    val profiles: StateFlow<List<ProxyProfile>> = repository.profiles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), emptyList())

    val activeProfile: StateFlow<ProxyProfile?> = repository.activeProfile
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), null)

    val settings: StateFlow<AppSettings> = repository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), AppSettings())

    val vpnState = VpnStateHolder.state

    fun newProfileId(): String = repository.newProfileId()

    fun saveProfile(profile: ProxyProfile) {
        viewModelScope.launch { repository.upsertProfile(profile) }
    }

    fun deleteProfile(id: String) {
        viewModelScope.launch { repository.deleteProfile(id) }
    }

    fun selectProfile(id: String) {
        viewModelScope.launch { repository.setActiveProfile(id) }
    }

    fun duplicateProfile(profile: ProxyProfile) {
        viewModelScope.launch {
            repository.upsertProfile(
                profile.copy(id = repository.newProfileId(), name = "${profile.name} (2)"),
            )
        }
    }

    fun setThemeMode(mode: ThemeMode) = update { it.copy(themeMode = mode) }

    fun setDynamicColor(enabled: Boolean) = update { it.copy(dynamicColor = enabled) }

    fun setDnsServer(value: String) = update { it.copy(dnsServer = value) }

    fun setMtu(value: Int) = update { it.copy(mtu = value.coerceIn(576, 9000)) }

    fun setEnableIpv6(enabled: Boolean) = update { it.copy(enableIpv6 = enabled) }

    fun setBypassLan(enabled: Boolean) = update { it.copy(bypassLan = enabled) }

    fun setAutoStart(enabled: Boolean) = update { it.copy(autoStart = enabled) }

    fun setStopOnNetworkLoss(enabled: Boolean) = update { it.copy(stopOnNetworkLoss = enabled) }

    fun resetSettings() = update {
        // 外观偏好属于个人习惯，重置网络参数时不要一并抹掉
        AppSettings(
            themeMode = it.themeMode,
            dynamicColor = it.dynamicColor,
            routingMode = it.routingMode,
            selectedApps = it.selectedApps,
        )
    }

    private fun update(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { repository.updateSettings(transform) }
    }

    companion object {
        private const val STOP_TIMEOUT = 5_000L

        val Factory = viewModelFactory {
            initializer { MainViewModel(AppContainer.proxyRepository) }
        }
    }
}
