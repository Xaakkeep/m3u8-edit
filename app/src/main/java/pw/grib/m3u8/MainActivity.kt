package pw.grib.m3u8

import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme


data class StreamItem(
    val title: String,
    val url: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = dynamicColorSchemeIfAvailable()) {
                M3u8EditorScreen()
            }
        }
    }
}

@Composable
private fun dynamicColorSchemeIfAvailable(): ColorScheme {
    val context = LocalContext.current
    val darkTheme = isSystemInDarkTheme()
    return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        if (darkTheme) darkColorScheme() else lightColorScheme()
    }
}


@Composable
private fun dynamicLightColorSchemeIfAvailable(): ColorScheme {
    val context = LocalContext.current
    return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
        dynamicLightColorScheme(context)
    } else {
        lightColorScheme()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun M3u8EditorScreen() {
    val context = LocalContext.current
    val items = remember { mutableStateListOf<StreamItem>().apply { addAll(loadItems(context)) } }

    var showDialog by remember { mutableStateOf(false) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }

    var showSaveDialog by remember { mutableStateOf(false) }
    var openedFileUri by remember { mutableStateOf<android.net.Uri?>(null) }


    fun syncStorage() {
        saveItems(context, items)
    }

    // Перезапись существующего файла (тап по файлу в диалоге -> его Uri)
    val overwriteLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                val m3u8Content = buildM3u8Text(items)
                // "wt" = write + truncate -> полная перезапись
                context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                    out.write(m3u8Content.toByteArray(Charsets.UTF_8))
                }
                Toast.makeText(context, "Файл перезаписан", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(context, "Ошибка перезаписи: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    // Экспорт в файл .m3u8
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.apple.mpegurl")
    ) { uri ->
        if (uri != null) {
            try {
                val m3u8Content = buildM3u8Text(items)
                context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                    out.write(m3u8Content.toByteArray(Charsets.UTF_8))
                }
                Toast.makeText(context, "Файл сохранён", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(context, "Ошибка сохранения: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    // Импорт существующего .m3u8 / .m3u
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val text = BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
                    val parsed = parseM3u8Text(text)
                    items.clear()
                    items.addAll(parsed)
                    syncStorage()
                    openedFileUri = uri
                    Toast.makeText(context, "Загружено записей: ${parsed.size}", Toast.LENGTH_SHORT)
                        .show()
                }
            } catch (e: Exception) {
                Toast.makeText(context, "Ошибка чтения файла: ${e.message}", Toast.LENGTH_LONG)
                    .show()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("M3U8 Редактор") },
                actions = {
                    IconButton(onClick = { importLauncher.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Default.FolderOpen, contentDescription = "Открыть файл")
                    }
                    IconButton(
                        onClick = {
                            if (items.isEmpty()) {
                                Toast.makeText(context, "Список пуст", Toast.LENGTH_SHORT).show()
                            } else {
                                showSaveDialog = true
                            }
                        }
                    ) {
                        Icon(Icons.Default.Save, contentDescription = "Сохранить в .m3u8")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingIndex = null
                    showDialog = true
                }
            ) {
                Icon(Icons.Default.Add, contentDescription = "Добавить")
            }
        }
    ) { innerPadding ->
        if (items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Список пуст.\nНажмите «+», чтобы добавить Title и URL",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(items) { index, item ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                editingIndex = index
                                showDialog = true
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = item.url,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = {
                                    items.removeAt(index)
                                    syncStorage()
                                }
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = "Удалить",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }

        if (showSaveDialog) {
            AlertDialog(
                onDismissRequest = { showSaveDialog = false },
                title = { Text("Сохранение") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (openedFileUri != null) {
                            TextButton(
                                onClick = {
                                    val targetUri = openedFileUri
                                    showSaveDialog = false
                                    if (targetUri != null) {
                                        try {
                                            val m3u8Content = buildM3u8Text(items)
                                            context.contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                                                out.write(m3u8Content.toByteArray(Charsets.UTF_8))
                                            }
                                            Toast.makeText(context, "Текущий файл перезаписан", Toast.LENGTH_SHORT).show()
                                        } catch (e: Exception) {
                                            Toast.makeText(context, "Ошибка записи: ${e.message}", Toast.LENGTH_LONG).show()
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Перезаписать открытый файл")
                            }
                        }
                        TextButton(
                            onClick = {
                                showSaveDialog = false
                                overwriteLauncher.launch(
                                    arrayOf(
                                        "application/vnd.apple.mpegurl",
                                        "audio/x-mpegurl",
                                        "*/*"
                                    )
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Выбрать файл для перезаписи...")
                        }
                        TextButton(
                            onClick = {
                                showSaveDialog = false
                                exportLauncher.launch("playlist.m3u8")
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Создать новый файл")
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showSaveDialog = false }) {
                        Text("Отмена")
                    }
                }
            )
        }

        if (showDialog) {
            val currentItem = editingIndex?.let { items.getOrNull(it) }
            ItemEditDialog(
                initialTitle = currentItem?.title ?: "",
                initialUrl = currentItem?.url ?: "",
                isEdit = currentItem != null,
                onDismiss = { showDialog = false },
                onConfirm = { newTitle, newUrl ->
                    val idx = editingIndex
                    if (idx != null && idx in items.indices) {
                        items[idx] = StreamItem(newTitle, newUrl)
                    } else {
                        items.add(StreamItem(newTitle, newUrl))
                    }
                    syncStorage()
                    showDialog = false
                }
            )
        }
    }
}

@Composable
fun ItemEditDialog(
    initialTitle: String,
    initialUrl: String,
    isEdit: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit
) {
    var title by remember { mutableStateOf(initialTitle) }
    var url by remember { mutableStateOf(initialUrl) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isEdit) "Редактировать запись" else "Новая запись") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title (Название)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("URL (Ссылка на поток)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (title.isNotBlank() && url.isNotBlank()) {
                        onConfirm(title.trim(), url.trim())
                    }
                }
            ) {
                Text("Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена")
            }
        }
    )
}

private fun buildM3u8Text(items: List<StreamItem>): String {
    return buildString {
        appendLine("#EXTM3U")
        for (item in items) {
            appendLine("#EXTINF:-1,${item.title}")
            appendLine(item.url)
        }
    }
}

private fun parseM3u8Text(text: String): List<StreamItem> {
    val result = mutableListOf<StreamItem>()
    var pendingTitle: String? = null
    for (rawLine in text.lines()) {
        val line = rawLine.removePrefix("\uFEFF").trim()
        if (line.isEmpty() || line.startsWith("#EXTM3U", ignoreCase = true)) continue
        if (line.startsWith("#EXTINF:", ignoreCase = true)) {
            val commaIndex = line.indexOf(',')
            pendingTitle = if (commaIndex != -1 && commaIndex + 1 < line.length) {
                line.substring(commaIndex + 1).trim()
            } else {
                "Без названия"
            }
        } else if (!line.startsWith("#")) {
            result.add(StreamItem(pendingTitle ?: "Поток ${result.size + 1}", line))
            pendingTitle = null
        }
    }
    return result
}

private fun saveItems(context: Context, items: List<StreamItem>) {
    val jsonArray = JSONArray()
    items.forEach { item ->
        val obj = JSONObject().apply {
            put("title", item.title)
            put("url", item.url)
        }
        jsonArray.put(obj)
    }
    context.getSharedPreferences("m3u8_prefs", Context.MODE_PRIVATE)
        .edit()
        .putString("items_json", jsonArray.toString())
        .apply()
}

private fun loadItems(context: Context): List<StreamItem> {
    val raw = context.getSharedPreferences("m3u8_prefs", Context.MODE_PRIVATE)
        .getString("items_json", null) ?: return emptyList()
    val result = mutableListOf<StreamItem>()
    val jsonArray = JSONArray(raw)
    for (i in 0 until jsonArray.length()) {
        val obj = jsonArray.getJSONObject(i)
        result.add(StreamItem(obj.getString("title"), obj.getString("url")))
    }
    return result
}

