package xion.wakeuponlan.ui.main

import android.content.Intent
import android.net.Uri
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiFind
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import xion.wakeuponlan.network.DeviceCommandType
import xion.wakeuponlan.network.RemotePcClient
import xion.wakeuponlan.network.UpdateChecker

private val BgBlack = Color(0xFF050505)
private val CardSurface = Color(0xFF141414)
private val CircleSurface = Color(0xFF121212)
private val PlaySurface = Color(0xFF222224)
private val BorderGray = Color(0xFF242426)
private val MutedText = Color(0xFF8E8E93)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    onItemClick: (NavKey) -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: RemotePcViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Devices, 1 = Settings
    var showAddSheet by remember { mutableStateOf(false) }
    var actionTarget by remember { mutableStateOf<SavedDevice?>(null) }
    var pairingTarget by remember { mutableStateOf<SavedDevice?>(null) }

    state.pendingCommand?.let { pending ->
        val target = state.selectedDevice
        AlertDialog(
            onDismissRequest = viewModel::dismissPendingCommand,
            containerColor = CardSurface,
            title = { Text("Confirm ${pending.label}", color = Color.White) },
            text = {
                Text(
                    "Send ${pending.label.lowercase()} command to ${target?.name ?: "PC"}?",
                    color = MutedText
                )
            },
            confirmButton = {
                Button(
                    onClick = viewModel::confirmPendingCommand,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = Color.White
                    )
                ) {
                    Text(pending.label)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissPendingCommand) {
                    Text("Cancel", color = Color.White)
                }
            }
        )
    }

    if (showAddSheet) {
        AddDeviceSheet(
            state = state,
            onDismiss = { showAddSheet = false },
            onScan = viewModel::scanWifiSubnet,
            onFetchByIp = { ip, onLoaded -> viewModel.fetchAndAddByIp(ip, onLoaded) },
            onSave = { name, ip, mac ->
                viewModel.saveDevice(SavedDevice(name = name, ipAddress = ip, macAddress = mac))
                showAddSheet = false
            },
            onSelectDiscovered = { meta ->
                viewModel.addOrSelectDiscovered(meta)
                showAddSheet = false
            }
        )
    }

    actionTarget?.let { target ->
        DeviceActionsSheet(
            device = target,
            onDismiss = { actionTarget = null },
            onUnlockFingerprint = {
                actionTarget = null
                viewModel.selectDevice(target.id)
                if (target.pairingKey.isBlank()) {
                    pairingTarget = target
                } else {
                    val activity = context as? FragmentActivity
                    if (activity == null) {
                        viewModel.reportError("Biometric prompt requires FragmentActivity.")
                    } else {
                        authenticateWithFingerprint(
                            activity = activity,
                            title = "Unlock ${target.name}",
                            subtitle = "Verify your fingerprint to unlock your Windows PC",
                            onSuccess = { viewModel.unlockSelectedDevice() },
                            onError = { msg -> viewModel.reportError(msg) }
                        )
                    }
                }
            },
            onEditPairingKey = {
                actionTarget = null
                pairingTarget = target
            },
            onWake = {
                viewModel.selectDevice(target.id)
                viewModel.wakeSelectedDevice()
                actionTarget = null
            },
            onCommand = { cmd ->
                viewModel.selectDevice(target.id)
                viewModel.requestCommand(cmd)
                actionTarget = null
            },
            onDelete = {
                viewModel.removeDevice(target.id)
                actionTarget = null
            }
        )
    }

    pairingTarget?.let { target ->
        var keyInput by remember(target.id) { mutableStateOf(target.pairingKey) }
        AlertDialog(
            onDismissRequest = { pairingTarget = null },
            containerColor = CardSurface,
            title = { Text("Pair ${target.name}", color = Color.White) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Enter the Pairing Key from WakeUpOnLan-xion on your PC:",
                        color = MutedText,
                        fontSize = 13.sp
                    )
                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = { keyInput = it },
                        label = { Text("Pairing Key") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.updatePairingKey(target.id, keyInput)
                        pairingTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color.Black
                    )
                ) {
                    Text("Save Key")
                }
            },
            dismissButton = {
                TextButton(onClick = { pairingTarget = null }) {
                    Text("Cancel", color = Color.White)
                }
            }
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = BgBlack,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Wifi,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        text = if (selectedTab == 0) "Wake on LAN" else "Settings",
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (selectedTab == 0) {
                    Surface(
                        onClick = { showAddSheet = true },
                        shape = CircleShape,
                        color = CardSurface,
                        border = BorderStroke(1.dp, BorderGray),
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "Add device",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(BgBlack)
                    .navigationBarsPadding()
            ) {
                HorizontalDivider(color = Color(0xFF1A1A1C), thickness = 1.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BottomTabItem(
                        label = "Devices",
                        icon = Icons.Rounded.DesktopWindows,
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        modifier = Modifier.weight(1f)
                    )
                    BottomTabItem(
                        label = "Settings",
                        icon = Icons.Rounded.Settings,
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    ) { innerPadding ->
        if (selectedTab == 0) {
            DevicesContent(
                state = state,
                onWakeCenter = {
                    val active = state.selectedDevice
                    if (active == null) {
                        showAddSheet = true
                    } else {
                        viewModel.wakeSelectedDevice()
                    }
                },
                onDeviceClick = { device ->
                    viewModel.selectDevice(device.id)
                    actionTarget = device
                },
                onDevicePlay = { device ->
                    viewModel.selectDevice(device.id)
                    viewModel.wakeSelectedDevice()
                },
                onAddClick = { showAddSheet = true },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            )
        } else {
            SettingsContent(
                state = state,
                onSave = viewModel::updateSettings,
                onCheckUpdates = viewModel::checkForAppUpdate,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            )
        }
    }
}

@Composable
private fun DevicesContent(
    state: RemotePcUiState,
    onWakeCenter: () -> Unit,
    onDeviceClick: (SavedDevice) -> Unit,
    onDevicePlay: (SavedDevice) -> Unit,
    onAddClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.weight(1f))

        // Hero Circular Power Button
        Surface(
            onClick = onWakeCenter,
            shape = CircleShape,
            color = CircleSurface,
            border = BorderStroke(1.dp, BorderGray),
            modifier = Modifier.size(152.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.PowerSettingsNew,
                    contentDescription = "Wake device",
                    tint = Color.White,
                    modifier = Modifier.size(56.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(22.dp))

        Text(
            text = if (state.selectedDevice != null) {
                "Tap to wake ${state.selectedDevice?.name}"
            } else {
                "Tap to wake a device"
            },
            color = MutedText,
            fontSize = 15.sp
        )

        state.statusMessage?.let { msg ->
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = msg,
                color = if (state.isError) Color(0xFFFF6961) else Color(0xFF8E8E93),
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        // Bottom Device Card(s)
        if (state.devices.isEmpty()) {
            Surface(
                onClick = onAddClick,
                shape = RoundedCornerShape(20.dp),
                color = CardSurface,
                border = BorderStroke(1.dp, BorderGray),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 20.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DesktopWindows,
                            contentDescription = null,
                            tint = MutedText,
                            modifier = Modifier.size(28.dp)
                        )
                        Column {
                            Text(
                                text = "Add your PC",
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Tap + to scan Wi-Fi or enter IP",
                                color = MutedText,
                                fontSize = 13.sp
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = PlaySurface,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(state.devices, key = { it.id }) { device ->
                    val isSelected = device.id == state.selectedDevice?.id
                    DeviceRowCard(
                        device = device,
                        isSelected = isSelected,
                        onClick = { onDeviceClick(device) },
                        onPlayClick = { onDevicePlay(device) }
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceRowCard(
    device: SavedDevice,
    isSelected: Boolean,
    onClick: () -> Unit,
    onPlayClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = CardSurface,
        border = BorderStroke(
            width = 1.dp,
            color = if (isSelected) Color(0xFF3A3A3E) else BorderGray
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.DesktopWindows,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(28.dp)
                )
                Column {
                    Text(
                        text = device.name,
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = device.ipAddress,
                        color = MutedText,
                        fontSize = 13.sp,
                        maxLines = 1
                    )
                }
            }

            Surface(
                onClick = onPlayClick,
                shape = CircleShape,
                color = PlaySurface,
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Wake ${device.name}",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun BottomTabItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tint = if (selected) Color.White else MutedText
    Column(
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            color = tint,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
        )
        Spacer(modifier = Modifier.height(3.dp))
        Box(
            modifier = Modifier
                .width(44.dp)
                .height(2.dp)
                .clip(CircleShape)
                .background(if (selected) Color.White else Color.Transparent)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeviceActionsSheet(
    device: SavedDevice,
    onDismiss: () -> Unit,
    onUnlockFingerprint: () -> Unit,
    onEditPairingKey: () -> Unit,
    onWake: () -> Unit,
    onCommand: (DeviceCommandType) -> Unit,
    onDelete: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = CardSurface,
        contentColor = Color.White
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = device.name,
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${device.ipAddress} · ${device.macAddress}",
                        color = MutedText,
                        fontSize = 13.sp
                    )
                }
                Row {
                    TextButton(onClick = onEditPairingKey) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = "Pairing Key",
                            tint = Color.White
                        )
                    }
                    TextButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Remove",
                            tint = Color(0xFFFF6961)
                        )
                    }
                }
            }

            HorizontalDivider(color = BorderGray)

            SheetActionButton(
                label = if (device.pairingKey.isBlank()) {
                    "Pair for Fingerprint Unlock"
                } else {
                    "Unlock PC (Fingerprint)"
                },
                icon = Icons.Rounded.Fingerprint,
                tint = Color(0xFF64D2FF),
                onClick = onUnlockFingerprint
            )
            SheetActionButton(
                label = "Wake (Magic Packet)",
                icon = Icons.Rounded.PlayArrow,
                onClick = onWake
            )
            SheetActionButton(
                label = "Lock PC",
                icon = Icons.Rounded.Lock,
                onClick = { onCommand(DeviceCommandType.LOCK) }
            )
            SheetActionButton(
                label = "Sleep",
                icon = Icons.Rounded.Bedtime,
                onClick = { onCommand(DeviceCommandType.SLEEP) }
            )
            SheetActionButton(
                label = "Reboot",
                icon = Icons.Rounded.RestartAlt,
                onClick = { onCommand(DeviceCommandType.REBOOT) }
            )
            SheetActionButton(
                label = "Shutdown",
                icon = Icons.Rounded.PowerSettingsNew,
                tint = Color(0xFFFF6961),
                onClick = { onCommand(DeviceCommandType.SHUTDOWN) }
            )
        }
    }
}

@Composable
private fun SheetActionButton(
    label: String,
    icon: ImageVector,
    tint: Color = Color.White,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF1C1C1E),
        border = BorderStroke(1.dp, BorderGray),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = tint)
            Text(text = label, color = tint, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddDeviceSheet(
    state: RemotePcUiState,
    onDismiss: () -> Unit,
    onScan: () -> Unit,
    onFetchByIp: (String, (xion.wakeuponlan.network.PcMetadata) -> Unit) -> Unit,
    onSave: (String, String, String) -> Unit,
    onSelectDiscovered: (xion.wakeuponlan.network.PcMetadata) -> Unit
) {
    var name by remember { mutableStateOf("Main PC") }
    var ip by remember { mutableStateOf("") }
    var mac by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = CardSurface,
        contentColor = Color.White
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Add PC",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )

            OutlinedButton(
                onClick = onScan,
                enabled = !state.isScanning,
                border = BorderStroke(1.dp, BorderGray),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (state.isScanning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.WifiFind,
                        contentDescription = null,
                        tint = Color.White
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text("Scan Wi-Fi for WakeUpOnLan-xion", color = Color.White)
            }

            if (state.discoveredDevices.isNotEmpty()) {
                Text("Discovered PCs", color = MutedText, fontSize = 12.sp)
                state.discoveredDevices.forEach { dev ->
                    Surface(
                        onClick = { onSelectDiscovered(dev) },
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF1C1C1E),
                        border = BorderStroke(1.dp, BorderGray),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(dev.deviceName, color = Color.White, fontWeight = FontWeight.Medium)
                                Text("${dev.ipAddress} · ${dev.macAddress}", color = MutedText, fontSize = 12.sp)
                            }
                            Text("Add", color = Color.White, fontSize = 13.sp)
                        }
                    }
                }
            }

            HorizontalDivider(color = BorderGray)

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Device Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = ip,
                onValueChange = { ip = it },
                label = { Text("IP Address") },
                placeholder = { Text("192.168.1.10") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = mac,
                onValueChange = { mac = it },
                label = { Text("MAC Address") },
                placeholder = { Text("AA:BB:CC:DD:EE:FF") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        onFetchByIp(ip) { meta ->
                            name = meta.deviceName
                            ip = meta.ipAddress
                            mac = meta.macAddress
                        }
                    },
                    enabled = !state.isFetchingInfo && ip.isNotBlank(),
                    border = BorderStroke(1.dp, BorderGray),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (state.isFetchingInfo) "Fetching..." else "Auto-Fill", color = Color.White)
                }

                Button(
                    onClick = {
                        if (ip.isNotBlank() && mac.isNotBlank()) {
                            onSave(name.ifBlank { "Main PC" }, ip.trim(), mac.trim().uppercase())
                        }
                    },
                    enabled = ip.isNotBlank() && mac.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color.Black
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Save")
                }
            }
        }
    }
}

@Composable
private fun SettingsContent(
    state: RemotePcUiState,
    onSave: (Int, String, Boolean) -> Unit,
    onCheckUpdates: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var portText by remember(state.wolPort) { mutableStateOf(state.wolPort.toString()) }
    var broadcastText by remember(state.broadcastIp) { mutableStateOf(state.broadcastIp) }
    var confirmDestructive by remember(state.confirmDestructive) { mutableStateOf(state.confirmDestructive) }

    Column(
        modifier = modifier
            .padding(horizontal = 20.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = CardSurface,
            border = BorderStroke(1.dp, BorderGray),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Network",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Wake-on-LAN UDP Port") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = broadcastText,
                    onValueChange = { broadcastText = it },
                    label = { Text("Broadcast IP") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Windows Companion Port: ${RemotePcClient.REMOTE_PORT} (TCP/UDP)",
                    color = MutedText,
                    fontSize = 12.sp
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = CardSurface,
            border = BorderStroke(1.dp, BorderGray),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Confirm Reboot & Shutdown",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Ask before powering off your PC",
                        color = MutedText,
                        fontSize = 12.sp
                    )
                }
                Switch(
                    checked = confirmDestructive,
                    onCheckedChange = { confirmDestructive = it }
                )
            }
        }

        Button(
            onClick = {
                onSave(
                    portText.toIntOrNull() ?: RemotePcClient.DEFAULT_WOL_PORT,
                    broadcastText,
                    confirmDestructive
                )
            },
            colors = ButtonDefaults.buttonColors(
                containerColor = Color.White,
                contentColor = Color.Black
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Text("Save Settings", fontWeight = FontWeight.SemiBold)
        }

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = CardSurface,
            border = BorderStroke(1.dp, BorderGray),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Updates",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Current version: v${UpdateChecker.CURRENT_VERSION}",
                    color = MutedText,
                    fontSize = 13.sp
                )
                state.statusMessage?.let { msg ->
                    Text(
                        text = msg,
                        color = if (state.isError) Color(0xFFFF6961) else MutedText,
                        fontSize = 12.sp
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onCheckUpdates,
                        enabled = !state.isCheckingUpdate,
                        border = BorderStroke(1.dp, BorderGray),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = if (state.isCheckingUpdate) "Checking..." else "Check for Updates",
                            color = Color.White
                        )
                    }

                    val update = state.updateResult
                    if (update != null && update.hasUpdate) {
        Button(
            onClick = {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(update.downloadUrl))
                context.startActivity(intent)
            },
            colors = ButtonDefaults.buttonColors(
                containerColor = Color.White,
                contentColor = Color.Black
            ),
            modifier = Modifier.weight(1f)
        ) {
            Text("Download v${update.latestVersion}")
        }
        }
    }
}
}
}
}

private fun authenticateWithFingerprint(
    activity: FragmentActivity,
    title: String,
    subtitle: String,
    onSuccess: () -> Unit,
    onError: (String) -> Unit
) {
    val manager = BiometricManager.from(activity)
    val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
        BiometricManager.Authenticators.BIOMETRIC_WEAK
    if (manager.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
        onError("Fingerprint authentication is not available or not enrolled on this phone.")
        return
    }

    val executor = ContextCompat.getMainExecutor(activity)
    val prompt = BiometricPrompt(
        activity,
        executor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                    errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON
                ) {
                    onError(errString.toString())
                }
            }
        }
    )

    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle(title)
        .setSubtitle(subtitle)
        .setNegativeButtonText("Cancel")
        .setAllowedAuthenticators(authenticators)
        .build()

    prompt.authenticate(info)
}
