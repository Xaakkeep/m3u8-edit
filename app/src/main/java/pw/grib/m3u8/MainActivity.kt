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
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(
    val versionCode: Int,
    val tagName: String,
    val releaseNotes: String,
    val apkUrl: String
)

suspend fun checkGitHubUpdate(owner: String, repo: String): ReleaseInfo? = withContext(Dispatchers.IO) {
    try {
        val url = URL("https://api.github.com/repos/Xaakkeep/m3u8-edit/releases/latest")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "M3U8-Editor-Android")
            connectTimeout = 5000
            readTimeout = 5000
        }
        if (conn.responseCode != 200) return@withContext null

        val jsonText = conn.inputStream.bufferedReader().use { it.readText() }
        val json = JSONObject(jsonText)

        val tagName = json.getString("tag_name") // например "v0.25"
        val remoteCode = tagName.substringAfterLast('.').toIntOrNull() ?: return@withContext null
        if (remoteCode <= BuildConfig.VERSION_CODE) return@withContext null

        val notes = json.optString("body", "Доступна новая версия приложения.")
        val assets = json.getJSONArray("assets")
        var apkUrl: String? = null
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            val name = asset.getString("name")
            if (name.endsWith(".apk")) {
                apkUrl = asset.getString("browser_download_url")
                break
            }
        }

        if (apkUrl != null) ReleaseInfo(remoteCode, tagName, notes, apkUrl) else null
    } catch (_: Exception) {
        null
    }
}

suspend fun downloadAndInstallApk(context: Context, apkUrl: String) {
    // На Android 8+ проверяем разрешение на установку из неизвестных источников для этого приложения
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
        Toast.makeText(context, "Разрешите установку обновлений для этого приложения", Toast.LENGTH_LONG).show()
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        )
        context.startActivity(intent)
        return
    }

    val apkFile = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val file = File(dir, "update.apk")
        URL(apkUrl).openStream().use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        file
    }

    val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", apkFile)
    val installIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(installIntent)
}

data class StreamItem(
    val title: String,
    val url: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Достаём URL и возможное название, если открыли из HDRezka
        val incomingUrl = if (intent?.action == Intent.ACTION_VIEW) {
            intent.dataString ?: ""
        } else {
            ""
        }
        val incomingTitle = intent?.getStringExtra("title")
            ?: intent?.getStringExtra(Intent.EXTRA_TITLE)
            ?: ""

        setContent {
            MaterialTheme(colorScheme = dynamicColorSchemeIfAvailable()) {
                M3u8EditorScreen(
                    initialIncomingUrl = incomingUrl,
                    initialIncomingTitle = incomingTitle
                )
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
fun M3u8EditorScreen(
    initialIncomingUrl: String = "",
    initialIncomingTitle: String = ""
) {

    val scope = rememberCoroutineScope()
    var availableUpdate by remember { mutableStateOf<ReleaseInfo?>(null) }
    var isDownloadingUpdate by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        availableUpdate = checkGitHubUpdate("Xaakkeep", "m3u8-edit")
    }


    val context = LocalContext.current
    val items = remember { mutableStateListOf<StreamItem>().apply { addAll(loadItems(context)) } }

    var showDialog by remember { mutableStateOf(initialIncomingUrl.isNotBlank()) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var prefillTitle by remember { mutableStateOf(initialIncomingTitle) }
    var prefillUrl by remember { mutableStateOf(initialIncomingUrl) }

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
                    prefillTitle = ""
                    prefillUrl = ""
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
                                exportLauncher.launch(suggestFileName(items))
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Создать новый файл (${suggestFileName(items)})")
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
                initialTitle = currentItem?.title ?: prefillTitle,
                initialUrl = currentItem?.url ?: prefillUrl,
                isEdit = currentItem != null,
                onDismiss = {
                    showDialog = false
                    prefillTitle = ""
                    prefillUrl = ""
                },
                onConfirm = { newTitle, newUrl ->
                    val idx = editingIndex
                    if (idx != null && idx in items.indices) {
                        items[idx] = StreamItem(newTitle, newUrl)
                    } else {
                        items.add(StreamItem(newTitle, newUrl))
                    }
                    syncStorage()
                    showDialog = false
                    prefillTitle = ""
                    prefillUrl = ""
                }
            )
        }

        val update = availableUpdate
        if (update != null) {
            AlertDialog(
                onDismissRequest = {
                    if (!isDownloadingUpdate) availableUpdate = null
                },
                title = { Text("Доступно обновление ${update.tagName}") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(update.releaseNotes)
                        if (isDownloadingUpdate) {
                            Spacer(modifier = Modifier.height(8.dp))
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                text = "Скачивание APK...",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = !isDownloadingUpdate,
                        onClick = {
                            isDownloadingUpdate = true
                            scope.launch {
                                try {
                                    downloadAndInstallApk(context, update.apkUrl)
                                } catch (e: Exception) {
                                    Toast.makeText(
                                        context,
                                        "Ошибка обновления: ${e.message}",
                                        Toast.LENGTH_LONG
                                    ).show()
                                } finally {
                                    isDownloadingUpdate = false
                                    availableUpdate = null
                                }
                            }
                        }
                    ) {
                        Text("Обновить")
                    }
                },
                dismissButton = {
                    if (!isDownloadingUpdate) {
                        TextButton(onClick = { availableUpdate = null }) {
                            Text("Позже")
                        }
                    }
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

private fun suggestFileName(items: List<StreamItem>): String {
    val rawTitle = items.firstOrNull()?.title?.trim().orEmpty()
    val safeName = rawTitle
        .replace(Regex("""[\\/:*?"<>|]"""), "_")
        .trim('.')
        .trim()
    return if (safeName.isNotEmpty()) "$safeName.m3u8" else "playlist.m3u8"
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

