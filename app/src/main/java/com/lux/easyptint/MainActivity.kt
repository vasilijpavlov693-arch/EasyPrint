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
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.UUID

private const val PRINTER_WIDTH = 384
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
    var imageBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var imageScale by remember { mutableStateOf(1f) }
    var imageOffsetX by remember { mutableStateOf(0f) }
    var imageOffsetY by remember { mutableStateOf(0f) }
    val drawingStrokes = remember { mutableStateListOf<List<Offset>>() }
    var drawingEnabled by remember { mutableStateOf(false) }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    imageBitmap = BitmapFactory.decodeStream(stream)
                }
                imageScale = 1f
                imageOffsetX = 0f
                imageOffsetY = 0f
                drawingStrokes.clear()
                status = if (imageBitmap != null) "Изображение загружено" else "Не удалось открыть изображение"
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
        val source = imageBitmap
        if (activeSocket == null || !activeSocket.isConnected) {
            status = "Сначала подключитесь к принтеру"
            page = AppPage.CONNECTION
            return
        }
        if (source == null) {
            status = "Сначала выберите изображение"
            return
        }
        busy = true
        status = "Подготовка изображения…"
        val scale = imageScale
        val offsetX = imageOffsetX
        val offsetY = imageOffsetY
        val strokes = drawingStrokes.map { it.toList() }
        Thread {
            try {
                val bitmap = renderEditedImage(source, scale, offsetX, offsetY, strokes)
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
                            Text("Редактор изображения", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "Лист 384 × 576 точек. Масштаб меняет кадрирование, смещение задаёт расположение.",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(
                                onClick = { imagePicker.launch("image/*") },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(if (imageBitmap == null) "Выбрать изображение" else "Заменить изображение") }

                            if (imageBitmap != null) {
                                ImageEditorPreview(
                                    bitmap = imageBitmap!!,
                                    scale = imageScale,
                                    offsetX = imageOffsetX,
                                    offsetY = imageOffsetY,
                                    strokes = drawingStrokes,
                                    drawingEnabled = drawingEnabled,
                                    onStroke = { point ->
                                        if (drawingStrokes.isEmpty() || drawingStrokes.last().isNotEmpty()) {
                                            drawingStrokes.add(listOf(point))
                                        }
                                    },
                                    onDrag = { point ->
                                        if (drawingStrokes.isNotEmpty()) {
                                            val last = drawingStrokes.last()
                                            drawingStrokes[drawingStrokes.lastIndex] = last + point
                                        }
                                    }
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = drawingEnabled, onCheckedChange = { drawingEnabled = it })
                                    Text("Рисование поверх изображения")
                                }
                                Text("Кадрирование / масштаб: ${(imageScale * 100).toInt()}%")
                                Slider(
                                    value = imageScale,
                                    onValueChange = { imageScale = it },
                                    valueRange = 0.5f..2.5f
                                )
                                Text("Расположение по горизонтали")
                                Slider(value = imageOffsetX, onValueChange = { imageOffsetX = it }, valueRange = -1f..1f)
                                Text("Расположение по вертикали")
                                Slider(value = imageOffsetY, onValueChange = { imageOffsetY = it }, valueRange = -1f..1f)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { drawingStrokes.clear() },
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Очистить рисунок") }
                                    OutlinedButton(
                                        onClick = {
                                            imageScale = 1f
                                            imageOffsetX = 0f
                                            imageOffsetY = 0f
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Сбросить кадр") }
                                }
                            } else {
                                Text("Пока ничего не выбрано.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Button(
                                onClick = { printImageNow() },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = socket?.isConnected == true && !busy && imageBitmap != null
                            ) { Text(if (busy) "Подождите…" else "Напечатать изображение") }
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
private fun ImageEditorPreview(
    bitmap: Bitmap,
    scale: Float,
    offsetX: Float,
    offsetY: Float,
    strokes: List<List<Offset>>,
    drawingEnabled: Boolean,
    onStroke: (Offset) -> Unit,
    onDrag: (Offset) -> Unit
) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(2f / 3f)
            .pointerInput(drawingEnabled) {
                if (drawingEnabled) {
                    detectDragGestures(
                        onDragStart = { point ->
                            onStroke(Offset(
                                (point.x / size.width).coerceIn(0f, 1f),
                                (point.y / size.height).coerceIn(0f, 1f)
                            ))
                        },
                        onDrag = { change, _ ->
                            val point = change.position
                            onDrag(Offset(
                                (point.x / size.width).coerceIn(0f, 1f),
                                (point.y / size.height).coerceIn(0f, 1f)
                            ))
                        }
                    )
                }
            }
    ) {
        drawRect(ComposeColor.White)
        val baseScale = min(size.width / bitmap.width, size.height / bitmap.height)
        val drawScale = baseScale * scale
        val w = bitmap.width * drawScale
        val h = bitmap.height * drawScale
        val left = (size.width - w) / 2f + offsetX * size.width
        val top = (size.height - h) / 2f + offsetY * size.height
        drawImage(
            image = image,
            dstOffset = IntOffset(left.toInt(), top.toInt()),
            dstSize = IntSize(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1))
        )
        strokes.forEach { stroke ->
            stroke.zipWithNext().forEach { (a, b) ->
                drawLine(
                    color = ComposeColor.Black,
                    start = Offset(a.x * size.width, a.y * size.height),
                    end = Offset(b.x * size.width, b.y * size.height),
                    strokeWidth = 3.dp.toPx()
                )
            }
        }
    }
}

private fun renderEditedImage(
    source: Bitmap,
    scale: Float,
    offsetX: Float,
    offsetY: Float,
    strokes: List<List<Offset>>
): Bitmap {
    val width = PRINTER_WIDTH
    val height = 576
    val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(result)
    canvas.drawColor(Color.WHITE)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val baseScale = min(width.toFloat() / source.width, height.toFloat() / source.height)
    val drawScale = baseScale * scale
    val w = source.width * drawScale
    val h = source.height * drawScale
    val left = (width - w) / 2f + offsetX * width
    val top = (height - h) / 2f + offsetY * height
    canvas.drawBitmap(source, null, RectF(left, top, left + w, top + h), paint)
    val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 3f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    strokes.forEach { stroke ->
        stroke.zipWithNext().forEach { (a, b) ->
            canvas.drawLine(a.x * width, a.y * height, b.x * width, b.y * height, linePaint)
        }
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
