package com.lux.easyptint

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.min
import kotlin.math.max
import kotlin.math.roundToInt
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.UUID

private const val PRINTER_WIDTH = 384
private const val IMAGE_FRAME_HEIGHT = 384
private const val IMAGE_GAP = 12
private const val PREFS_NAME = "easyprint_settings"
private const val PREF_LAST_MAC = "last_printer_mac"
private const val PREF_DARK_MODE = "dark_mode"
private const val PREF_ACCENT = "accent_index"

private val accentColors = listOf(
    ComposeColor(0xFF10A37F),
    ComposeColor(0xFF3B82F6),
    ComposeColor(0xFF8B5CF6),
    ComposeColor(0xFFEC4899),
    ComposeColor(0xFFF97316),
    ComposeColor(0xFF14B8A6),
    ComposeColor(0xFFEAB308)
)
private val accentNames = listOf("Зелёный", "Синий", "Фиолетовый", "Розовый", "Оранжевый", "Бирюзовый", "Жёлтый")
private val SPP_UUID: UUID =
    UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

private data class EditableImage(
    val bitmap: Bitmap,
    val centerX: Float,
    val centerY: Float,
    val width: Float,
    val height: Float,
    val rotation: Float = 0f
)

private enum class PrintAlignment(val title: String) {
    LEFT("Слева"), CENTER("По центру"), RIGHT("Справа")
}

private enum class AppPage(val title: String) {
    PRINT("Печать"), CONNECTION("Подключение")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            EasyPrintApp()
        }
    }
}

@Composable
private fun EasyPrintApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, 0) }
    var darkMode by remember { mutableStateOf(prefs.getBoolean(PREF_DARK_MODE, true)) }
    var accentIndex by remember { mutableStateOf(prefs.getInt(PREF_ACCENT, 0).coerceIn(accentColors.indices)) }
    val accent = accentColors[accentIndex]
    val colors = if (darkMode) {
        darkColorScheme(
            primary = accent, onPrimary = ComposeColor.White,
            secondary = accent, onSecondary = ComposeColor.White,
            tertiary = accent, onTertiary = ComposeColor.White
        )
    } else {
        lightColorScheme(
            primary = accent, onPrimary = ComposeColor.White,
            secondary = accent, onSecondary = ComposeColor.White,
            tertiary = accent, onTertiary = ComposeColor.White
        )
    }
    MaterialTheme(colorScheme = colors) {
        Surface(modifier = Modifier.fillMaxSize()) {
            EasyPrintScreen(
                darkMode = darkMode,
                accentIndex = accentIndex,
                onDarkModeChange = {
                    darkMode = it
                    prefs.edit().putBoolean(PREF_DARK_MODE, it).apply()
                },
                onAccentChange = {
                    accentIndex = it
                    prefs.edit().putInt(PREF_ACCENT, it).apply()
                }
            )
        }
    }
}

@Composable
private fun EasyPrintScreen(
    darkMode: Boolean,
    accentIndex: Int,
    onDarkModeChange: (Boolean) -> Unit,
    onAccentChange: (Int) -> Unit
) {
    val context = LocalContext.current
    val activity = context as Activity
    val adapter = remember { BluetoothAdapter.getDefaultAdapter() }

    var page by remember { mutableStateOf(AppPage.PRINT) }
    var devices by remember { mutableStateOf<List<BluetoothDevice>>(emptyList()) }
    var connectedDevice by remember { mutableStateOf<BluetoothDevice?>(null) }
    var socket by remember { mutableStateOf<BluetoothSocket?>(null) }
    var status by remember { mutableStateOf("Проверка Bluetooth…") }
    var hasPermission by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < 31 ||
                context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    var textToPrint by remember { mutableStateOf("Привет!\nЭто EasyPrint.") }
    var fontSize by remember { mutableStateOf(30f) }
    var bold by remember { mutableStateOf(false) }
    var alignment by remember { mutableStateOf(PrintAlignment.CENTER) }
    var busy by remember { mutableStateOf(false) }
    var autoConnectAttempted by remember { mutableStateOf(false) }
    var showAppearance by remember { mutableStateOf(false) }
    var printMode by remember { mutableStateOf("Текст") }
    val editorImages = remember { androidx.compose.runtime.mutableStateListOf<EditableImage>() }
    var selectedImage by remember { mutableStateOf(-1) }
    var cropSource by remember { mutableStateOf<Bitmap?>(null) }
    var cropZoom by remember { mutableStateOf(1f) }
    var cropPan by remember { mutableStateOf(Offset.Zero) }
    var cropLeft by remember { mutableStateOf(0.09f) }
    var cropTop by remember { mutableStateOf(0.09f) }
    var cropRight by remember { mutableStateOf(0.91f) }
    var cropBottom by remember { mutableStateOf(0.91f) }
    var snapRotation by remember { mutableStateOf(true) }
    var lockAspectRatio by remember { mutableStateOf(false) }
    var snapToCanvasGrid by remember { mutableStateOf(true) }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    cropSource = BitmapFactory.decodeStream(stream)
                }
                cropZoom = 1f
                cropPan = Offset.Zero
                cropLeft = 0.09f
                cropTop = 0.09f
                cropRight = 0.91f
                cropBottom = 0.91f
            } catch (e: Exception) {
                status = "Ошибка открытия изображения: ${e.message}"
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
        if (granted) {
            try {
                devices = adapter?.bondedDevices?.toList() ?: emptyList()
                status = if (devices.isEmpty()) "Нет сопряжённых устройств" else "Выберите принтер"
            } catch (e: Exception) {
                status = "Bluetooth: ${e.message ?: "ошибка доступа"}"
            }
        } else {
            status = "Нужно разрешение «Устройства поблизости»"
        }
    }

    fun refreshDevices() {
        if (adapter == null) {
            status = "Это устройство не поддерживает Bluetooth"
            return
        }
        if (!hasPermission) {
            if (Build.VERSION.SDK_INT >= 31) {
                permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
            }
            return
        }
        try {
            devices = adapter.bondedDevices?.toList() ?: emptyList()
            status = if (devices.isEmpty()) "Нет сопряжённых устройств" else "Найдены сопряжённые устройства"
        } catch (e: Exception) {
            status = "Не удалось получить устройства: ${e.message}"
        }
    }

    fun connectTo(device: BluetoothDevice) {
        if (!hasPermission) {
            status = "Нет разрешения Bluetooth"
            return
        }
        busy = true
        status = "Подключение к принтеру…"
        Thread {
            var newSocket: BluetoothSocket? = null
            try {
                newSocket = device.createRfcommSocketToServiceRecord(SPP_UUID)
                newSocket.connect()
                activity.runOnUiThread {
                    try { socket?.close() } catch (_: Exception) {}
                    socket = newSocket
                    connectedDevice = device
                    context.getSharedPreferences(PREFS_NAME, 0)
                        .edit().putString(PREF_LAST_MAC, device.address).apply()
                    status = "Подключено: ${safeDeviceName(device)}"
                    busy = false
                }
            } catch (e: Exception) {
                try { newSocket?.close() } catch (_: Exception) {}
                activity.runOnUiThread {
                    socket = null
                    connectedDevice = null
                    status = "Ошибка подключения: ${e.message ?: e.javaClass.simpleName}"
                    busy = false
                }
            }
        }.start()
    }

    fun disconnect() {
        try { socket?.close() } catch (_: Exception) {}
        socket = null
        connectedDevice = null
        status = "Отключено"
    }

    fun printImageNow() {
        val activeSocket = socket
        val sources = editorImages.toList()
        if (activeSocket == null || !activeSocket.isConnected) {
            status = "Сначала подключитесь к принтеру"
            page = AppPage.CONNECTION
            return
        }
        if (sources.isEmpty()) {
            status = "Сначала добавьте изображения"
            return
        }
        busy = true
        status = "Подготовка изображения…"
        Thread {
            try {
                val bitmap = renderComposition(sources)
                val data = bitmapToEscPos(bitmap)
                activeSocket.outputStream.apply { write(data); flush() }
                activity.runOnUiThread {
                    status = "Изображение отправлено на печать"
                    busy = false
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    status = "Ошибка печати: ${e.message ?: e.javaClass.simpleName}"
                    busy = false
                }
            }
        }.start()
    }

    fun printNow() {
        val activeSocket = socket
        if (activeSocket == null || !activeSocket.isConnected) {
            status = "Сначала подключитесь к принтеру"
            page = AppPage.CONNECTION
            return
        }
        if (textToPrint.isBlank()) {
            status = "Введите текст для печати"
            return
        }

        busy = true
        status = "Подготовка изображения…"
        val content = textToPrint
        val size = fontSize
        val isBold = bold
        val align = alignment

        Thread {
            try {
                val bitmap = renderTextBitmap(content, size, isBold, align)
                val data = bitmapToEscPos(bitmap)
                val stream: OutputStream = activeSocket.outputStream
                stream.write(data)
                stream.flush()
                activity.runOnUiThread {
                    status = "Отправлено на печать"
                    busy = false
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    status = "Ошибка печати: ${e.message ?: e.javaClass.simpleName}"
                    busy = false
                }
            }
        }.start()
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 31 && !hasPermission) {
            permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            refreshDevices()
        }
    }

    LaunchedEffect(devices, hasPermission) {
        if (hasPermission && !autoConnectAttempted && devices.isNotEmpty()) {
            autoConnectAttempted = true
            val lastMac = context.getSharedPreferences(PREFS_NAME, 0)
                .getString(PREF_LAST_MAC, null)
            val lastDevice = devices.firstOrNull { it.address == lastMac }
            if (lastDevice != null) connectTo(lastDevice)
        }
    }

    Scaffold(
        bottomBar = {
            Column {
                if (page == AppPage.PRINT && printMode == "Изображение") {
                    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("Поворот 15°", fontSize = 11.sp, maxLines = 1)
                                Switch(checked = snapRotation, onCheckedChange = { snapRotation = it })
                            }
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("Пропорции", fontSize = 11.sp, maxLines = 1)
                                Switch(checked = lockAspectRatio, onCheckedChange = { lockAspectRatio = it })
                            }
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("Сетка", fontSize = 11.sp, maxLines = 1)
                                Switch(checked = snapToCanvasGrid, onCheckedChange = { snapToCanvasGrid = it })
                            }
                        }
                    }
                }
                NavigationBar {
                    AppPage.entries.forEach { destination ->
                        NavigationBarItem(
                            selected = page == destination,
                            onClick = { page = destination },
                            icon = { Text(if (destination == AppPage.PRINT) "🖨" else "🔗") },
                            label = { Text(destination.title) }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("EasyPrint", fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (page == AppPage.PRINT) "Простой редактор печати" else "Управление принтером",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(onClick = { showAppearance = true }) { Text("⚙") }
            }

            if (page == AppPage.CONNECTION) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Состояние", fontWeight = FontWeight.Bold)
                        Text(status)
                        if (connectedDevice != null && socket?.isConnected == true) {
                            Text("Принтер: ${safeDeviceName(connectedDevice!!)}")
                            Text(connectedDevice!!.address, fontSize = 12.sp)
                            Button(
                                onClick = { disconnect() },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !busy
                            ) { Text("Отключить") }
                        }
                        HorizontalDivider()
                        Text("Сопряжённые устройства", fontWeight = FontWeight.Bold)
                        Text("Сначала добавьте принтер в настройках Bluetooth Android.")
                        OutlinedButton(
                            onClick = { refreshDevices() },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy
                        ) { Text("Обновить список") }

                        if (devices.isEmpty()) {
                            Text("Сопряжённые устройства не найдены.")
                        } else {
                            devices.forEach { device ->
                                HorizontalDivider()
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(safeDeviceName(device), fontWeight = FontWeight.Medium)
                                    Text(device.address, fontSize = 12.sp)
                                    val isConnected = connectedDevice?.address == device.address &&
                                        socket?.isConnected == true
                                    Button(
                                        onClick = { connectTo(device) },
                                        modifier = Modifier.fillMaxWidth(),
                                        enabled = !busy && !isConnected
                                    ) {
                                        Text(if (isConnected) "Подключено" else "Подключить")
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Текст", "Изображение").forEach { mode ->
                        if (printMode == mode) {
                            Button(onClick = { printMode = mode }, modifier = Modifier.weight(1f)) { Text(mode) }
                        } else {
                            OutlinedButton(onClick = { printMode = mode }, modifier = Modifier.weight(1f)) { Text(mode) }
                        }
                    }
                }
                if (printMode == "Текст") {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text("Ваш текст", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "Введите содержимое, настройте вид и отправьте на принтер.",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = textToPrint,
                                onValueChange = { if (it.length <= 4000) textToPrint = it },
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 5,
                                label = { Text("Текст") },
                                placeholder = { Text("Введите текст…") }
                            )
                            Text("Размер шрифта", fontWeight = FontWeight.Medium)
                            Text("${fontSize.toInt()} px", color = MaterialTheme.colorScheme.primary)
                            Slider(value = fontSize, onValueChange = { fontSize = it }, valueRange = 18f..56f)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = bold, onCheckedChange = { bold = it })
                                Text("Жирный шрифт")
                            }
                            Text("Выравнивание")
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PrintAlignment.entries.forEach { option ->
                                    if (alignment == option) {
                                        Button(onClick = { alignment = option }) { Text(option.title) }
                                    } else {
                                        OutlinedButton(onClick = { alignment = option }) { Text(option.title) }
                                    }
                                }
                            }
                            Button(
                                onClick = { printNow() },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = socket?.isConnected == true && !busy && textToPrint.isNotBlank()
                            ) { Text(if (busy) "Подождите…" else "Напечатать") }
                        }
                    }
                } else {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("Холст композиции", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "Каждое изображение остаётся отдельным объектом. Выберите его касанием, затем используйте три управляющих угла.",
                                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(onClick = { imagePicker.launch("image/*") }, modifier = Modifier.fillMaxWidth()) {
                                Text("Добавить изображение")
                            }
                            if (editorImages.isEmpty()) {
                                Text("Холст пуст. Добавьте первое изображение.")
                            } else {
                                Text("Холст: 384 × ${compositionHeight(editorImages)} точек · объектов: ${editorImages.size}")
                                CompositionCanvas(
                                    items = editorImages,
                                    selectedIndex = selectedImage,
                                    snapTo15 = snapRotation,
                                    lockAspectRatio = lockAspectRatio,
                                    snapToCanvasGrid = snapToCanvasGrid,
                                    onSelect = { selectedImage = it },
                                    onMove = { index, dx, dy, snapGrid ->
                                        val old = editorImages[index]
                                        val radians = Math.toRadians(old.rotation.toDouble())
                                        val halfWidth = (kotlin.math.abs(old.width * kotlin.math.cos(radians)) +
                                            kotlin.math.abs(old.height * kotlin.math.sin(radians))).toFloat() / 2f
                                        val halfHeight = (kotlin.math.abs(old.width * kotlin.math.sin(radians)) +
                                            kotlin.math.abs(old.height * kotlin.math.cos(radians))).toFloat() / 2f
                                        var nextX = (old.centerX + dx).coerceIn(
                                            halfWidth + 12f, PRINTER_WIDTH - halfWidth - 12f
                                        )
                                        var nextY = (old.centerY + dy).coerceAtLeast(halfHeight + 12f)
                                        if (snapGrid) {
                                            val currentHeight = compositionHeight(editorImages).toFloat()
                                            val xTargets = listOf(
                                                halfWidth + 12f,
                                                PRINTER_WIDTH / 2f,
                                                PRINTER_WIDTH - halfWidth - 12f
                                            )
                                            val yTargets = listOf(
                                                halfHeight + 12f,
                                                currentHeight / 2f,
                                                currentHeight - halfHeight - 12f
                                            )
                                            xTargets.minByOrNull { kotlin.math.abs(it - nextX) }
                                                ?.takeIf { kotlin.math.abs(it - nextX) <= 10f }?.let { nextX = it }
                                            yTargets.minByOrNull { kotlin.math.abs(it - nextY) }
                                                ?.takeIf { kotlin.math.abs(it - nextY) <= 10f }?.let { nextY = it }
                                        }
                                        editorImages[index] = old.copy(centerX = nextX, centerY = nextY)
                                    },
                                    onResize = { index, dx, dy, signX, signY, keepRatio ->
                                        val old = editorImages[index]
                                        val localDx = dx
                                        val localDy = dy
                                        val rawWidth = (old.width + signX * localDx).coerceIn(24f, 1600f)
                                        val rawHeight = (old.height + signY * localDy).coerceIn(24f, 5000f)
                                        val newWidth: Float
                                        val newHeight: Float
                                        if (keepRatio) {
                                            val widthScale = rawWidth / old.width
                                            val heightScale = rawHeight / old.height
                                            val scale = if (kotlin.math.abs(widthScale - 1f) >=
                                                kotlin.math.abs(heightScale - 1f)) widthScale else heightScale
                                            val safeScale = scale.coerceIn(
                                                max(24f / old.width, 24f / old.height),
                                                min(1600f / old.width, 5000f / old.height)
                                            )
                                            newWidth = old.width * safeScale
                                            newHeight = old.height * safeScale
                                        } else {
                                            newWidth = rawWidth
                                            newHeight = rawHeight
                                        }
                                        val appliedLocalX = signX * (newWidth - old.width)
                                        val appliedLocalY = signY * (newHeight - old.height)
                                        val radians = Math.toRadians(old.rotation.toDouble())
                                        val worldDx = ((appliedLocalX * kotlin.math.cos(radians) -
                                            appliedLocalY * kotlin.math.sin(radians)) / 2.0).toFloat()
                                        val worldDy = ((appliedLocalX * kotlin.math.sin(radians) +
                                            appliedLocalY * kotlin.math.cos(radians)) / 2.0).toFloat()
                                        editorImages[index] = old.copy(
                                            centerX = old.centerX + worldDx,
                                            centerY = (old.centerY + worldDy).coerceAtLeast(newHeight / 2f + 12f),
                                            width = newWidth,
                                            height = newHeight
                                        )
                                    },
                                    onRotate = { index, angle ->
                                        editorImages[index] = editorImages[index].copy(rotation = angle)
                                    }
                                )
                                if (selectedImage in editorImages.indices) {
                                    val selected = editorImages[selectedImage]
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("Объект ${selectedImage + 1} · ${selected.rotation.roundToInt()}°")
                                        TextButton(onClick = {
                                            editorImages.removeAt(selectedImage)
                                            selectedImage = -1
                                        }) { Text("Удалить") }
                                    }
                                }
                            }
                            Button(
                                onClick = { printImageNow() },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = socket?.isConnected == true && !busy && editorImages.isNotEmpty()
                            ) { Text(if (busy) "Подождите…" else "Напечатать композицию") }
                        }
                    }
                }
                Text(
                    "384 точки · Монохромная печать",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (cropSource != null) {
        val source = cropSource!!
        AlertDialog(
            onDismissRequest = { cropSource = null },
            title = { Text("Кадрирование") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Тяните за края или углы рамки. Внутри рамки двигайте изображение одним пальцем или масштабируйте двумя.")
                    Canvas(
                        modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                            .pointerInput(source) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val widthPx = size.width.toFloat()
                                    val heightPx = size.height.toFloat()
                                    val leftPx = cropLeft * widthPx
                                    val rightPx = cropRight * widthPx
                                    val topPx = cropTop * heightPx
                                    val bottomPx = cropBottom * heightPx
                                    val hit = 42f
                                    val nearLeft = kotlin.math.abs(down.position.x - leftPx) <= hit &&
                                        down.position.y in (topPx - hit)..(bottomPx + hit)
                                    val nearRight = kotlin.math.abs(down.position.x - rightPx) <= hit &&
                                        down.position.y in (topPx - hit)..(bottomPx + hit)
                                    val nearTop = kotlin.math.abs(down.position.y - topPx) <= hit &&
                                        down.position.x in (leftPx - hit)..(rightPx + hit)
                                    val nearBottom = kotlin.math.abs(down.position.y - bottomPx) <= hit &&
                                        down.position.x in (leftPx - hit)..(rightPx + hit)
                                    val resizeLeft = nearLeft
                                    val resizeRight = !nearLeft && nearRight
                                    val resizeTop = nearTop
                                    val resizeBottom = !nearTop && nearBottom
                                    var previous = down.position
                                    var previousCentroid = down.position
                                    var previousSpan = 0f
                                    do {
                                        val event = awaitPointerEvent()
                                        val pressed = event.changes.filter { it.pressed }
                                        if (pressed.size >= 2) {
                                            val cx = pressed.map { it.position.x }.average().toFloat()
                                            val cy = pressed.map { it.position.y }.average().toFloat()
                                            var span = 0f
                                            pressed.forEach {
                                                val dx = it.position.x - cx
                                                val dy = it.position.y - cy
                                                span += kotlin.math.sqrt(dx * dx + dy * dy)
                                            }
                                            span /= pressed.size
                                            if (previousSpan > 0f && span > 0f) {
                                                cropZoom = (cropZoom * (span / previousSpan)).coerceIn(1f, 8f)
                                            }
                                            val panDelta = Offset(cx - previousCentroid.x, cy - previousCentroid.y)
                                            cropPan += Offset(panDelta.x / widthPx, panDelta.y / heightPx)
                                            previousCentroid = Offset(cx, cy)
                                            previousSpan = span
                                            event.changes.forEach { it.consume() }
                                        } else if (pressed.size == 1) {
                                            val change = pressed.first()
                                            val delta = change.position - previous
                                            if (resizeLeft || resizeRight || resizeTop || resizeBottom) {
                                                val minSize = 0.12f
                                                if (resizeLeft) cropLeft = (cropLeft + delta.x / widthPx).coerceIn(0f, cropRight - minSize)
                                                if (resizeRight) cropRight = (cropRight + delta.x / widthPx).coerceIn(cropLeft + minSize, 1f)
                                                if (resizeTop) cropTop = (cropTop + delta.y / heightPx).coerceIn(0f, cropBottom - minSize)
                                                if (resizeBottom) cropBottom = (cropBottom + delta.y / heightPx).coerceIn(cropTop + minSize, 1f)
                                            } else {
                                                cropPan += Offset(delta.x / widthPx, delta.y / heightPx)
                                            }
                                            previous = change.position
                                            previousCentroid = change.position
                                            previousSpan = 0f
                                            change.consume()
                                        }
                                    } while (pressed.isNotEmpty())
                                }
                            }
                    ) {
                        val frameLeft = cropLeft * size.width
                        val frameRight = cropRight * size.width
                        val frameTop = cropTop * size.height
                        val frameBottom = cropBottom * size.height
                        val frameWidth = frameRight - frameLeft
                        val frameHeight = frameBottom - frameTop
                        val base = max(size.width / source.width, size.height / source.height) * cropZoom
                        val imageWidth = source.width * base
                        val imageHeight = source.height * base
                        val rawLeft = (size.width - imageWidth) / 2f + cropPan.x * size.width
                        val rawTop = (size.height - imageHeight) / 2f + cropPan.y * size.height
                        val imageLeft = rawLeft.coerceIn(frameRight - imageWidth, frameLeft)
                        val imageTop = rawTop.coerceIn(frameBottom - imageHeight, frameTop)
                        drawRect(ComposeColor(0xFFE5E7EB))
                        drawContext.canvas.save()
                        drawContext.canvas.clipRect(frameLeft, frameTop, frameRight, frameBottom)
                        drawImage(
                            source.asImageBitmap(),
                            dstOffset = IntOffset(imageLeft.toInt(), imageTop.toInt()),
                            dstSize = IntSize(imageWidth.toInt().coerceAtLeast(1), imageHeight.toInt().coerceAtLeast(1))
                        )
                        drawContext.canvas.restore()
                        drawRect(
                            ComposeColor(0xFF1687FF),
                            Offset(frameLeft, frameTop),
                            androidx.compose.ui.geometry.Size(frameWidth, frameHeight),
                            style = Stroke(2.dp.toPx())
                        )
                        val handleRadius = 7.dp.toPx()
                        listOf(
                            Offset(frameLeft, frameTop), Offset(frameRight, frameTop),
                            Offset(frameLeft, frameBottom), Offset(frameRight, frameBottom)
                        ).forEach { point ->
                            drawCircle(ComposeColor.White, handleRadius, point)
                            drawCircle(ComposeColor(0xFF1687FF), handleRadius, point, style = Stroke(2.dp.toPx()))
                        }
                        drawLine(ComposeColor(0xFF1687FF), Offset(frameLeft, (frameTop + frameBottom) / 2),
                            Offset(frameRight, (frameTop + frameBottom) / 2), 1.dp.toPx(), alpha = 0.25f)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val viewWidth = 1000f
                    val viewHeight = 1000f
                    val frameLeft = cropLeft * viewWidth
                    val frameRight = cropRight * viewWidth
                    val frameTop = cropTop * viewHeight
                    val frameBottom = cropBottom * viewHeight
                    val frameWidth = frameRight - frameLeft
                    val frameHeight = frameBottom - frameTop
                    val base = max(viewWidth / source.width, viewHeight / source.height) * cropZoom
                    val imageWidth = source.width * base
                    val imageHeight = source.height * base
                    val rawLeft = (viewWidth - imageWidth) / 2f + cropPan.x * viewWidth
                    val rawTop = (viewHeight - imageHeight) / 2f + cropPan.y * viewHeight
                    val imageLeft = rawLeft.coerceIn(frameRight - imageWidth, frameLeft)
                    val imageTop = rawTop.coerceIn(frameBottom - imageHeight, frameTop)
                    val sourceLeft = ((frameLeft - imageLeft) / base).toInt().coerceIn(0, source.width - 1)
                    val sourceTop = ((frameTop - imageTop) / base).toInt().coerceIn(0, source.height - 1)
                    val sourceRight = ((frameRight - imageLeft) / base).toInt().coerceIn(sourceLeft + 1, source.width)
                    val sourceBottom = ((frameBottom - imageTop) / base).toInt().coerceIn(sourceTop + 1, source.height)
                    val cropped = Bitmap.createBitmap(
                        source, sourceLeft, sourceTop,
                        sourceRight - sourceLeft, sourceBottom - sourceTop
                    )
                    val objectHeight = PRINTER_WIDTH * (cropped.height.toFloat() / cropped.width)
                    val bottom = if (editorImages.isEmpty()) 12f else compositionHeight(editorImages).toFloat()
                    editorImages.add(
                        EditableImage(
                            cropped, PRINTER_WIDTH / 2f,
                            bottom + objectHeight / 2f, PRINTER_WIDTH.toFloat(), objectHeight
                        )
                    )
                    selectedImage = editorImages.lastIndex
                    cropSource = null
                }) { Text("Добавить на холст") }
            },
            dismissButton = { TextButton(onClick = { cropSource = null }) { Text("Отмена") } }
        )
    }

    if (showAppearance) {
        AlertDialog(
            onDismissRequest = { showAppearance = false },
            title = { Text("Оформление") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Тёмная тема", fontWeight = FontWeight.Medium)
                            Text("Светлая или тёмная палитра", fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = darkMode, onCheckedChange = onDarkModeChange)
                    }
                    HorizontalDivider()
                    Text("Основной цвет", fontWeight = FontWeight.Medium)
                    Text("Выберите акцентный цвет интерфейса.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        accentColors.indices.chunked(4).forEach { group ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                group.forEach { index ->
                                    Button(
                                        onClick = { onAccentChange(index) },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = accentColors[index],
                                            contentColor = ComposeColor.White
                                        ),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(if (accentIndex == index) "✓" else "●")
                                    }
                                }
                            }
                        }
                    }
                    Text("Выбран: ${accentNames[accentIndex]}",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = { showAppearance = false }) { Text("Готово") }
            }
        )
    }
}

@Composable
private fun CompositionCanvas(
    items: List<EditableImage>,
    selectedIndex: Int,
    snapTo15: Boolean,
    lockAspectRatio: Boolean,
    snapToCanvasGrid: Boolean,
    onSelect: (Int) -> Unit,
    onMove: (Int, Float, Float, Boolean) -> Unit,
    onResize: (Int, Float, Float, Float, Float, Boolean) -> Unit,
    onRotate: (Int, Float) -> Unit
) {
    val canvasHeight = compositionHeight(items).coerceAtLeast(160)
    val latestSelectedIndex by rememberUpdatedState(selectedIndex)
    Canvas(
        modifier = Modifier.fillMaxWidth()
            .aspectRatio(PRINTER_WIDTH.toFloat() / canvasHeight.toFloat())
            .pointerInput(items.size, snapTo15, lockAspectRatio, snapToCanvasGrid) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val px = down.position.x * PRINTER_WIDTH / size.width
                    val py = down.position.y * canvasHeight / size.height

                    fun objectAt(x: Float, y: Float): Int {
                        return items.indices.reversed().firstOrNull { index ->
                            val item = items[index]
                            val radians = Math.toRadians((-item.rotation).toDouble())
                            val dx = x - item.centerX
                            val dy = y - item.centerY
                            val localX = dx * kotlin.math.cos(radians) - dy * kotlin.math.sin(radians)
                            val localY = dx * kotlin.math.sin(radians) + dy * kotlin.math.cos(radians)
                            kotlin.math.abs(localX) <= item.width / 2f &&
                                kotlin.math.abs(localY) <= item.height / 2f
                        } ?: -1
                    }

                    fun rotatedPoint(item: EditableImage, localX: Float, localY: Float): Offset {
                        val radians = Math.toRadians(item.rotation.toDouble())
                        return Offset(
                            item.centerX + (localX * kotlin.math.cos(radians) -
                                localY * kotlin.math.sin(radians)).toFloat(),
                            item.centerY + (localX * kotlin.math.sin(radians) +
                                localY * kotlin.math.cos(radians)).toFloat()
                        )
                    }

                    fun nearHandle(point: Offset, x: Float, y: Float): Boolean {
                        val hx = point.x * size.width / PRINTER_WIDTH
                        val hy = point.y * size.height / canvasHeight
                        val dx = x - hx
                        val dy = y - hy
                        return kotlin.math.sqrt(dx * dx + dy * dy) <= 32.dp.toPx()
                    }

                    // Handles of the selected object take priority over overlapping objects.
                    var activeIndex = latestSelectedIndex
                    var activeMode = "none"
                    var startPointerAngle = 0f
                    var startRotation = 0f
                    if (activeIndex in items.indices) {
                        val item = items[activeIndex]
                        if (nearHandle(rotatedPoint(item, -item.width / 2f, -item.height / 2f), down.position.x, down.position.y)) {
                            activeMode = "resize"
                        } else if (nearHandle(rotatedPoint(item, item.width / 2f, -item.height / 2f), down.position.x, down.position.y)) {
                            activeMode = "rotate"
                            startPointerAngle = Math.toDegrees(
                                kotlin.math.atan2((py - item.centerY).toDouble(), (px - item.centerX).toDouble())
                            ).toFloat()
                            startRotation = item.rotation
                        }
                    }

                    if (activeMode == "none") {
                        activeIndex = objectAt(px, py)
                        if (activeIndex >= 0) activeMode = "move"
                    }
                    onSelect(activeIndex)

                    var previous = down.position
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break

                        if (activeIndex in items.indices && activeMode != "none") {
                            val delta = change.position - previous
                            val dx = delta.x * PRINTER_WIDTH / size.width
                            val dy = delta.y * canvasHeight / size.height
                            val item = items[activeIndex]

                            when (activeMode) {
                                "move" -> onMove(activeIndex, dx, dy, snapToCanvasGrid)
                                "resize" -> {
                                    val radians = Math.toRadians((-item.rotation).toDouble())
                                    val localDx = (dx * kotlin.math.cos(radians) -
                                        dy * kotlin.math.sin(radians)).toFloat()
                                    val localDy = (dx * kotlin.math.sin(radians) +
                                        dy * kotlin.math.cos(radians)).toFloat()
                                    onResize(activeIndex, localDx, localDy, -1f, -1f, lockAspectRatio)
                                }
                                "rotate" -> {
                                    val currentX = change.position.x * PRINTER_WIDTH / size.width
                                    val currentY = change.position.y * canvasHeight / size.height
                                    val currentAngle = Math.toDegrees(
                                        kotlin.math.atan2(
                                            (currentY - item.centerY).toDouble(),
                                            (currentX - item.centerX).toDouble()
                                        )
                                    ).toFloat()
                                    var angleDelta = currentAngle - startPointerAngle
                                    while (angleDelta > 180f) angleDelta -= 360f
                                    while (angleDelta < -180f) angleDelta += 360f
                                    val rawAngle = startRotation + angleDelta
                                    val angle = if (snapTo15) (rawAngle / 15f).roundToInt() * 15f else rawAngle
                                    onRotate(activeIndex, angle)
                                }
                            }
                            change.consume()
                        }
                        previous = change.position
                    }
                }
            }
    ) {
        drawRect(ComposeColor.White)
        val sx = size.width / PRINTER_WIDTH
        val sy = size.height / canvasHeight
        items.forEachIndexed { index, item ->
            val left = (item.centerX - item.width / 2f) * sx
            val top = (item.centerY - item.height / 2f) * sy
            val w = item.width * sx
            val h = item.height * sy
            withTransform({ rotate(item.rotation, Offset(left + w / 2f, top + h / 2f)) }) {
                drawImage(
                    item.bitmap.asImageBitmap(),
                    dstOffset = IntOffset(left.toInt(), top.toInt()),
                    dstSize = IntSize(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1))
                )
                if (index == selectedIndex) {
                    drawRect(
                        ComposeColor(0xFF1687FF), Offset(left, top),
                        androidx.compose.ui.geometry.Size(w, h), style = Stroke(2.dp.toPx())
                    )
                    val radius = 13.dp.toPx()
                    val handles = listOf(
                        Triple(Offset(left, top), "↗↙", ComposeColor(0xFF2563EB)),
                        Triple(Offset(left + w, top), "↻", ComposeColor(0xFF16A34A))
                    )
                    handles.forEach { (point, symbol, color) ->
                        drawCircle(ComposeColor.White, radius + 2.dp.toPx(), point)
                        drawCircle(color, radius, point)
                        drawContext.canvas.nativeCanvas.drawText(
                            symbol,
                            point.x,
                            point.y + 5.dp.toPx(),
                            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                this.color = android.graphics.Color.WHITE
                                textSize = 14.dp.toPx()
                                textAlign = Paint.Align.CENTER
                                typeface = Typeface.DEFAULT_BOLD
                            }
                        )
                    }
                }
            }
        }
    }
}

private fun compositionHeight(items: List<EditableImage>): Int {
    if (items.isEmpty()) return 384
    val bounds = items.map { item ->
        val angle = Math.toRadians(item.rotation.toDouble())
        val rotatedHeight = (kotlin.math.abs(item.width * kotlin.math.sin(angle)) +
            kotlin.math.abs(item.height * kotlin.math.cos(angle))).toFloat()
        (item.centerY - rotatedHeight / 2f) to (item.centerY + rotatedHeight / 2f)
    }
    val bottom = bounds.maxOf { it.second }
    val top = bounds.minOf { it.first }
    return (bottom - min(0f, top) + 24f).toInt().coerceIn(1, 100000)
}

private fun renderComposition(items: List<EditableImage>): Bitmap {
    val height = compositionHeight(items)
    val result = Bitmap.createBitmap(PRINTER_WIDTH, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(result)
    canvas.drawColor(Color.WHITE)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    items.forEach { item ->
        canvas.save()
        canvas.rotate(item.rotation, item.centerX, item.centerY)
        val rect = RectF(item.centerX - item.width / 2f, item.centerY - item.height / 2f,
            item.centerX + item.width / 2f, item.centerY + item.height / 2f)
        canvas.drawBitmap(item.bitmap, null, rect, paint)
        canvas.restore()
    }
    return result
}

private fun safeDeviceName(device: BluetoothDevice): String {
    return try {
        device.name ?: "Bluetooth-принтер"
    } catch (_: SecurityException) {
        "Bluetooth-принтер"
    }
}

private fun renderTextBitmap(
    source: String,
    fontSizePx: Float,
    bold: Boolean,
    alignment: PrintAlignment
): Bitmap {
    val margin = 12f
    val maxTextWidth = PRINTER_WIDTH - margin * 2
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        textSize = fontSizePx
        typeface = if (bold) Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        else Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        textAlign = when (alignment) {
            PrintAlignment.LEFT -> Paint.Align.LEFT
            PrintAlignment.CENTER -> Paint.Align.CENTER
            PrintAlignment.RIGHT -> Paint.Align.RIGHT
        }
    }

    val lines = mutableListOf<String>()
    source.replace("\r", "").split("\n").forEach { paragraph ->
        if (paragraph.isEmpty()) {
            lines.add("")
        } else {
            var rest = paragraph
            while (rest.isNotEmpty()) {
                val count = paint.breakText(rest, true, maxTextWidth, null).coerceAtLeast(1)
                lines.add(rest.substring(0, count))
                rest = rest.substring(count)
            }
        }
    }

    val metrics = paint.fontMetrics
    val lineHeight = (metrics.descent - metrics.ascent + 5f).toInt().coerceAtLeast(1)
    val height = (margin * 2 + lines.size * lineHeight + 8).toInt().coerceAtLeast(80)
    val bitmap = Bitmap.createBitmap(PRINTER_WIDTH, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(Color.WHITE)

    val x = when (alignment) {
        PrintAlignment.LEFT -> margin
        PrintAlignment.CENTER -> PRINTER_WIDTH / 2f
        PrintAlignment.RIGHT -> PRINTER_WIDTH - margin
    }
    var baseline = margin - metrics.ascent
    lines.forEach { line ->
        canvas.drawText(line, x, baseline, paint)
        baseline += lineHeight
    }
    return bitmap
}

private fun bitmapToEscPos(bitmap: Bitmap): ByteArray {
    val bytesPerRow = (bitmap.width + 7) / 8
    val output = ByteArrayOutputStream()
    output.write(byteArrayOf(
        0x1D, 0x76, 0x30, 0x00,
        (bytesPerRow and 0xFF).toByte(),
        ((bytesPerRow shr 8) and 0xFF).toByte(),
        (bitmap.height and 0xFF).toByte(),
        ((bitmap.height shr 8) and 0xFF).toByte()
    ))

    for (y in 0 until bitmap.height) {
        for (byteIndex in 0 until bytesPerRow) {
            var value = 0
            for (bit in 0..7) {
                val x = byteIndex * 8 + bit
                if (x < bitmap.width) {
                    val pixel = bitmap.getPixel(x, y)
                    val luminance = (
                        Color.red(pixel) * 0.299 +
                            Color.green(pixel) * 0.587 +
                            Color.blue(pixel) * 0.114
                        ).toInt()
                    if (luminance < 160) value = value or (1 shl (7 - bit))
                }
            }
            output.write(value)
        }
    }
    output.write(byteArrayOf(10, 10, 10, 10))
    return output.toByteArray()
}
