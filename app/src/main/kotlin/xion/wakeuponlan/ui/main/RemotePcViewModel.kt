package xion.wakeuponlan.ui.main

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import xion.wakeuponlan.network.AppUpdateResult
import xion.wakeuponlan.network.DeviceCommandType
import xion.wakeuponlan.network.PcMetadata
import xion.wakeuponlan.network.RemotePcClient
import xion.wakeuponlan.network.UpdateChecker
import java.util.UUID

data class SavedDevice(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val ipAddress: String,
    val macAddress: String,
    val pairingKey: String = ""
)

data class RemotePcUiState(
    val devices: List<SavedDevice> = emptyList(),
    val selectedDeviceId: String? = null,
    val discoveredDevices: List<PcMetadata> = emptyList(),
    val isScanning: Boolean = false,
    val isFetchingInfo: Boolean = false,
    val wolPort: Int = RemotePcClient.DEFAULT_WOL_PORT,
    val broadcastIp: String = "255.255.255.255",
    val confirmDestructive: Boolean = true,
    val pendingCommand: DeviceCommandType? = null,
    val isCheckingUpdate: Boolean = false,
    val updateResult: AppUpdateResult? = null,
    val statusMessage: String? = null,
    val isError: Boolean = false
) {
    val selectedDevice: SavedDevice?
        get() = devices.firstOrNull { it.id == selectedDeviceId } ?: devices.firstOrNull()
}

class RemotePcViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("wakeuponlan_xion_prefs", Context.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(loadInitialState())
    val uiState: StateFlow<RemotePcUiState> = _uiState.asStateFlow()

    private fun loadInitialState(): RemotePcUiState {
        val loadedDevices = loadDevices()
        val selectedId = prefs.getString("selected_device_id", null) ?: loadedDevices.firstOrNull()?.id
        return RemotePcUiState(
            devices = loadedDevices,
            selectedDeviceId = selectedId,
            wolPort = prefs.getInt("wol_port", RemotePcClient.DEFAULT_WOL_PORT),
            broadcastIp = prefs.getString("broadcast_ip", "255.255.255.255") ?: "255.255.255.255",
            confirmDestructive = prefs.getBoolean("confirm_destructive", true)
        )
    }

    fun selectDevice(id: String) {
        _uiState.update { it.copy(selectedDeviceId = id) }
        prefs.edit().putString("selected_device_id", id).apply()
    }

    fun addOrSelectDiscovered(meta: PcMetadata) {
        val existing = _uiState.value.devices.firstOrNull {
            it.macAddress.equals(meta.macAddress, ignoreCase = true) ||
                it.ipAddress == meta.ipAddress
        }
        if (existing != null) {
            val updated = existing.copy(
                name = meta.deviceName.ifBlank { existing.name },
                ipAddress = meta.ipAddress,
                macAddress = meta.macAddress
            )
            saveDevice(updated)
        } else {
            saveDevice(
                SavedDevice(
                    name = meta.deviceName.ifBlank { "Main PC" },
                    ipAddress = meta.ipAddress,
                    macAddress = meta.macAddress
                )
            )
        }
    }

    fun saveDevice(device: SavedDevice) {
        _uiState.update { state ->
            val list = state.devices.toMutableList()
            val idx = list.indexOfFirst { it.id == device.id }
            if (idx >= 0) {
                list[idx] = device
            } else {
                list.add(device)
            }
            persistDevices(list, device.id)
            state.copy(
                devices = list,
                selectedDeviceId = device.id,
                statusMessage = "Saved ${device.name}",
                isError = false
            )
        }
    }

    fun removeDevice(id: String) {
        _uiState.update { state ->
            val list = state.devices.filterNot { it.id == id }
            val nextSelected = if (state.selectedDeviceId == id) list.firstOrNull()?.id else state.selectedDeviceId
            persistDevices(list, nextSelected)
            state.copy(devices = list, selectedDeviceId = nextSelected)
        }
    }

    fun fetchAndAddByIp(ip: String, onLoaded: (PcMetadata) -> Unit = {}) {
        val cleanIp = ip.trim()
        if (cleanIp.isEmpty()) {
            _uiState.update { it.copy(statusMessage = "Enter a PC IP address first.", isError = true) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isFetchingInfo = true, statusMessage = null) }
            RemotePcClient.fetchMetadata(cleanIp).fold(
                onSuccess = { meta ->
                    _uiState.update { it.copy(isFetchingInfo = false, isError = false) }
                    onLoaded(meta)
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isFetchingInfo = false,
                            statusMessage = "Could not reach $cleanIp:${RemotePcClient.REMOTE_PORT} (${err.message})",
                            isError = true
                        )
                    }
                }
            )
        }
    }

    fun scanWifiSubnet() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isScanning = true,
                    statusMessage = "Scanning Wi-Fi subnet...",
                    isError = false
                )
            }
            val found = RemotePcClient.scanSubnet()
            _uiState.update { state ->
                state.copy(
                    isScanning = false,
                    discoveredDevices = found,
                    statusMessage = if (found.isEmpty()) {
                        "No PC found on port ${RemotePcClient.REMOTE_PORT}."
                    } else {
                        "Found ${found.size} PC(s) on Wi-Fi."
                    },
                    isError = found.isEmpty()
                )
            }
        }
    }

    fun wakeSelectedDevice() {
        val target = _uiState.value.selectedDevice
        if (target == null) {
            _uiState.update { it.copy(statusMessage = "Tap + to add a PC first.", isError = true) }
            return
        }
        val state = _uiState.value
        viewModelScope.launch {
            RemotePcClient.sendWakeOnLan(
                macAddress = target.macAddress,
                broadcastIp = state.broadcastIp,
                port = state.wolPort
            ).fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            statusMessage = "Wake packet sent to ${target.name} (${target.macAddress})",
                            isError = false
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            statusMessage = "Failed to send Wake packet: ${err.message}",
                            isError = true
                        )
                    }
                }
            )
        }
    }

    fun requestCommand(command: DeviceCommandType) {
        val target = _uiState.value.selectedDevice
        if (target == null) {
            _uiState.update { it.copy(statusMessage = "Tap + to add a PC first.", isError = true) }
            return
        }
        if (command.destructive && _uiState.value.confirmDestructive) {
            _uiState.update { it.copy(pendingCommand = command) }
        } else {
            executeCommand(target, command)
        }
    }

    fun confirmPendingCommand() {
        val cmd = _uiState.value.pendingCommand ?: return
        val target = _uiState.value.selectedDevice ?: return
        _uiState.update { it.copy(pendingCommand = null) }
        executeCommand(target, cmd)
    }

    fun dismissPendingCommand() {
        _uiState.update { it.copy(pendingCommand = null) }
    }

    fun updateSettings(wolPort: Int, broadcastIp: String, confirmDestructive: Boolean) {
        val validPort = wolPort.coerceIn(1, 65535)
        val cleanBroadcast = broadcastIp.trim().ifEmpty { "255.255.255.255" }
        prefs.edit()
            .putInt("wol_port", validPort)
            .putString("broadcast_ip", cleanBroadcast)
            .putBoolean("confirm_destructive", confirmDestructive)
            .apply()
        _uiState.update {
            it.copy(
                wolPort = validPort,
                broadcastIp = cleanBroadcast,
                confirmDestructive = confirmDestructive,
                statusMessage = "Settings saved",
                isError = false
            )
        }
    }

    fun clearStatus() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun updatePairingKey(deviceId: String, pairingKey: String) {
        _uiState.update { state ->
            val updated = state.devices.map { d ->
                if (d.id == deviceId) d.copy(pairingKey = pairingKey.trim()) else d
            }
            persistDevices(updated, state.selectedDeviceId)
            state.copy(
                devices = updated,
                statusMessage = "Pairing key saved",
                isError = false
            )
        }
    }

    fun unlockSelectedDevice() {
        val target = _uiState.value.selectedDevice
        if (target == null) {
            _uiState.update { it.copy(statusMessage = "Tap + to add a PC first.", isError = true) }
            return
        }
        if (target.pairingKey.isBlank()) {
            _uiState.update { it.copy(statusMessage = "Set Pairing Key for ${target.name} first.", isError = true) }
            return
        }
        viewModelScope.launch {
            RemotePcClient.sendUnlockRequest(
                ipAddress = target.ipAddress,
                macAddress = target.macAddress,
                pairingKey = target.pairingKey
            ).fold(
                onSuccess = { msg ->
                    _uiState.update { it.copy(statusMessage = msg, isError = false) }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            statusMessage = "Unlock failed: ${err.message}",
                            isError = true
                        )
                    }
                }
            )
        }
    }

    fun reportError(message: String) {
        _uiState.update { it.copy(statusMessage = message, isError = true) }
    }

    fun checkForAppUpdate() {
        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingUpdate = true, statusMessage = null) }
            UpdateChecker.checkLatestRelease().fold(
                onSuccess = { res ->
                    _uiState.update {
                        it.copy(
                            isCheckingUpdate = false,
                            updateResult = res,
                            statusMessage = if (res.hasUpdate) {
                                "Update v${res.latestVersion} available!"
                            } else {
                                "You are on the latest version (v${res.currentVersion})."
                            },
                            isError = false
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isCheckingUpdate = false,
                            statusMessage = err.message ?: "Update check failed",
                            isError = true
                        )
                    }
                }
            )
        }
    }

    private fun executeCommand(target: SavedDevice, command: DeviceCommandType) {
        viewModelScope.launch {
            RemotePcClient.sendCommand(target.ipAddress, target.macAddress, command).fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            statusMessage = "${command.label} sent to ${target.name}",
                            isError = false
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            statusMessage = "Failed to send ${command.label}: ${err.message}",
                            isError = true
                        )
                    }
                }
            )
        }
    }

    private fun loadDevices(): List<SavedDevice> {
        val raw = prefs.getString("saved_devices_json", null)
        if (!raw.isNullOrBlank()) {
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    SavedDevice(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        name = o.optString("name", "Main PC"),
                        ipAddress = o.optString("ip", ""),
                        macAddress = o.optString("mac", ""),
                        pairingKey = o.optString("pairingKey", "")
                    )
                }
            }.getOrDefault(emptyList())
        }

        // Migrate single-device prefs if present
        val oldIp = prefs.getString("ip_address", "") ?: ""
        val oldMac = prefs.getString("mac_address", "") ?: ""
        val oldName = prefs.getString("device_name", "") ?: ""
        if (oldIp.isNotBlank() && oldMac.isNotBlank()) {
            return listOf(SavedDevice(name = oldName.ifBlank { "Main PC" }, ipAddress = oldIp, macAddress = oldMac))
        }
        return emptyList()
    }

    private fun persistDevices(list: List<SavedDevice>, selectedId: String?) {
        val arr = JSONArray()
        list.forEach { d ->
            arr.put(
                JSONObject()
                    .put("id", d.id)
                    .put("name", d.name)
                    .put("ip", d.ipAddress)
                    .put("mac", d.macAddress)
                    .put("pairingKey", d.pairingKey)
            )
        }
        prefs.edit()
            .putString("saved_devices_json", arr.toString())
            .putString("selected_device_id", selectedId)
            .apply()
    }
}
