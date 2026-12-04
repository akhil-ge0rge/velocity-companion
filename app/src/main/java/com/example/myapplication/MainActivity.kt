package com.example.myapplication

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.myapplication.ui.DeviceScreen
import com.example.myapplication.ui.ScanScreen
import com.example.myapplication.ui.components.Label
import com.example.myapplication.ui.components.PopButton
import com.example.myapplication.ui.theme.Ink
import com.example.myapplication.ui.theme.MyApplicationTheme
import com.example.myapplication.ui.theme.TextPrimary
import com.example.myapplication.ui.theme.TextSecondary

class MainActivity : ComponentActivity() {

    private var permissionsGranted by mutableStateOf(false)
    private var bluetoothOn by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            MyApplicationTheme {
                Surface(Modifier.fillMaxSize()) {
                    WatchApp(
                        permissionsGranted = permissionsGranted,
                        bluetoothOn = bluetoothOn,
                        onPermissionsResult = { refreshStatus() },
                        onBluetoothResult = { refreshStatus() },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        permissionsGranted = REQUIRED_PERMISSIONS.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
        val manager = getSystemService(BLUETOOTH_SERVICE) as android.bluetooth.BluetoothManager
        bluetoothOn = manager.adapter?.isEnabled == true
    }

    companion object {
        val REQUIRED_PERMISSIONS: Array<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }
    }
}

@Composable
private fun WatchApp(
    permissionsGranted: Boolean,
    bluetoothOn: Boolean,
    onPermissionsResult: () -> Unit,
    onBluetoothResult: () -> Unit,
    vm: WatchViewModel = viewModel(),
) {
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { onPermissionsResult() }
    val enableBtLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { onBluetoothResult() }

    when {
        !vm.isBluetoothSupported -> Message("This device doesn't support Bluetooth.")

        !permissionsGranted -> Message(
            text = "Watch Manager needs Bluetooth permission to find and connect to your watch.",
            button = "Allow Bluetooth",
            onClick = { permissionLauncher.launch(MainActivity.REQUIRED_PERMISSIONS) },
        )

        !bluetoothOn -> Message(
            text = "Bluetooth is off.",
            button = "Turn on Bluetooth",
            onClick = { enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) },
        )

        else -> {
            LaunchedEffect(Unit) { vm.onReady() }

            val selected by vm.selected.collectAsStateWithLifecycle()
            val device = selected
            if (device == null) {
                val devices by vm.devices.collectAsStateWithLifecycle()
                val scanning by vm.isScanning.collectAsStateWithLifecycle()
                ScanScreen(
                    devices = devices,
                    isScanning = scanning,
                    onScan = vm::startScan,
                    onStop = vm::stopScan,
                    onDeviceClick = vm::open,
                )
            } else {
                val state by vm.connectionState.collectAsStateWithLifecycle()
                val info by vm.info.collectAsStateWithLifecycle()
                val error by vm.error.collectAsStateWithLifecycle()
                BackHandler(onBack = vm::close)
                DeviceScreen(
                    device = device,
                    state = state,
                    info = info,
                    error = error,
                    onBack = vm::close,
                    onReconnect = vm::reconnect,
                    onRefreshHealth = vm::refreshHealth,
                    onMeasure = vm::startMeasure,
                    onStopMeasure = vm::stopMeasure,
                    onSyncHistory = vm::syncHistory,
                    onSyncTime = vm::syncTimeWithPhone,
                    onSetManualTime = vm::setManualTime,
                    onSetWatchFace = vm::setWatchFace,
                    onFindWatch = vm::findWatch,
                    onStopFindingPhone = vm::stopFindingPhone,
                    onSaveSchedule = vm::saveSchedule,
                )
            }
        }
    }
}

@Composable
private fun Message(text: String, button: String? = null, onClick: () -> Unit = {}) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Ink)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(24.dp),
    ) {
        Spacer(Modifier.weight(1f))
        Label("Watch manager")
        Spacer(Modifier.height(12.dp))
        Text("almost\nthere.", style = MaterialTheme.typography.displayLarge, color = TextPrimary)
        Spacer(Modifier.height(16.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = TextSecondary)
        Spacer(Modifier.weight(1f))
        if (button != null) PopButton(button, onClick, fullWidth = true)
    }
}
