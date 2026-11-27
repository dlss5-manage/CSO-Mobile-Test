package id.offlinelauncher

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private enum class Screen { HOME, BASE, PLAY, SETTINGS, CREDITS }

@Composable
fun LauncherApp() {
    MaterialTheme(colorScheme = darkColorScheme()) {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                var screen by remember { mutableStateOf(Screen.HOME) }
                BackHandler(enabled = screen != Screen.HOME) { screen = Screen.HOME }
                val back = { screen = Screen.HOME }
                when (screen) {
                    Screen.HOME -> HomeScreen { screen = it }
                    Screen.BASE -> BaseFilesScreen(back)
                    Screen.PLAY -> PlayScreen(back)
                    Screen.SETTINGS -> SettingsScreen(back)
                    Screen.CREDITS -> CreditsScreen(back)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Home

@Composable
private fun HomeScreen(go: (Screen) -> Unit) {
    val ctx = LocalContext.current
    val ready = remember { BaseFileImporter.status(ctx) != null }

    Row(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalArrangement = Arrangement.spacedBy(40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("OFFLINE LAUNCHER", fontSize = 34.sp, fontWeight = FontWeight.Black)
            Spacer(Modifier.height(8.dp))
            Text(
                "Proyek penggemar, tidak berafiliasi dengan Valve maupun Nexon.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MenuButton("PLAY", enabled = ready) { go(Screen.PLAY) }
            MenuButton("BASE FILES") { go(Screen.BASE) }
            MenuButton("SETTINGS") { go(Screen.SETTINGS) }
            MenuButton("CREDITS") { go(Screen.CREDITS) }
            if (!ready) {
                Text(
                    "Pilih folder instalasi Counter-Strike Nexon dari PC-mu di BASE FILES sebelum bermain.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun MenuButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().height(52.dp),
    ) {
        Text(text, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ScreenScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Kembali") }
            Spacer(Modifier.width(12.dp))
            Text(
                title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
        }
        content()
    }
}

// ---------------------------------------------------------------- Base Files

@Composable
private fun BaseFilesScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf(BaseFileImporter.status(ctx)) }
    var message by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<ImportProgress?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val busy = job != null

    // Jangan keluar layar ini selagi impor berjalan.
    BackHandler(enabled = busy) { }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            job = scope.launch {
                try {
                    runCatching {
                        ctx.contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION,
                        )
                    }
                    message = "Memindai folder…"
                    when (val r = BaseFileImporter.scan(ctx, uri)) {
                        is ScanOutcome.Invalid -> message = r.reason
                        is ScanOutcome.Ok -> {
                            message = "Menyalin ${r.result.files.size} file…"
                            BaseFileImporter.importFiles(ctx, uri, r.result) { progress = it }
                            status = BaseFileImporter.status(ctx)
                            message = "Selesai."
                        }
                    }
                } catch (e: CancellationException) {
                    message = "Dibatalkan. Pilih folder yang sama lagi untuk melanjutkan."
                    throw e
                } catch (e: Exception) {
                    message = "Gagal: ${e.message}"
                } finally {
                    progress = null
                    job = null
                }
            }
        }
    }

    ScreenScaffold("Base Files", onBack = { if (!busy) onBack() }) {
        Text(
            "Pilih folder instalasi Counter-Strike Nexon yang sudah kamu salin dari PC (Steam). " +
                "Hanya data game (model, suara, map, sprite, tekstur) yang disalin ke penyimpanan " +
                "aplikasi. File .exe/.dll tidak disalin, dan tidak ada file Nexon atau Valve yang " +
                "ikut di dalam aplikasi ini."
        )
        status?.let { (files, bytes) ->
            Text(
                "Terpasang: $files file • ${BaseFileImporter.fmt(bytes)}",
                fontWeight = FontWeight.Bold,
            )
        }
        progress?.let { p ->
            LinearProgressIndicator(
                progress = {
                    (p.doneBytes.toFloat() / p.totalBytes.coerceAtLeast(1)).coerceIn(0f, 1f)
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "${p.doneFiles}/${p.totalFiles} file • " +
                    "${BaseFileImporter.fmt(p.doneBytes)} / ${BaseFileImporter.fmt(p.totalBytes)}"
            )
            Text(p.current.takeLast(80), style = MaterialTheme.typography.bodySmall)
        }
        message?.let { Text(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (busy) {
                OutlinedButton(onClick = { job?.cancel() }) { Text("Batal") }
            } else {
                Button(onClick = { message = null; picker.launch(null) }) {
                    Text("Pilih Folder…")
                }
                if (status != null) {
                    OutlinedButton(onClick = {
                        BaseFileImporter.clear(ctx)
                        status = null
                        message = "Data impor dihapus."
                    }) { Text("Hapus data impor") }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Play

@Composable
private fun PlayScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    val maps = remember { GameLauncher.findMaps(ctx) }
    var mode by remember { mutableStateOf(GameMode.BASIC) }
    var map by remember { mutableStateOf(maps.firstOrNull().orEmpty()) }
    var bots by remember { mutableFloatStateOf(10f) }
    var level by remember { mutableStateOf(BotLevel.NORMAL) }
    var mapMenu by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    ScreenScaffold("Play", onBack) {
        Text("Mode", fontWeight = FontWeight.Bold)
        GameMode.entries.forEach { m ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = mode == m, onClick = { mode = m })
                Text(m.label)
            }
        }

        Text("Map", fontWeight = FontWeight.Bold)
        Box {
            OutlinedButton(onClick = { mapMenu = true }, enabled = maps.isNotEmpty()) {
                Text(map.ifEmpty { "Tidak ada map ditemukan" })
            }
            DropdownMenu(expanded = mapMenu, onDismissRequest = { mapMenu = false }) {
                maps.forEach { m ->
                    DropdownMenuItem(
                        text = { Text(m) },
                        onClick = { map = m; mapMenu = false },
                    )
                }
            }
        }

        Text("Jumlah bot: ${bots.toInt()}", fontWeight = FontWeight.Bold)
        Slider(
            value = bots,
            onValueChange = { bots = it },
            valueRange = 0f..31f,
            steps = 30,
        )

        Text("Level bot", fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BotLevel.entries.forEach { l ->
                FilterChip(
                    selected = level == l,
                    onClick = { level = l },
                    label = { Text(l.label) },
                )
            }
        }

        Button(
            enabled = map.isNotEmpty(),
            onClick = {
                GameLauncher.start(
                    ctx,
                    LaunchConfig(mode, map, bots.toInt(), level),
                    prefs.getString("nick", "Player").orEmpty(),
                    prefs.getFloat("sens", 3f),
                ).onSuccess { errorMsg = null }
                    .onFailure { errorMsg = it.message }
            },
        ) { Text("MULAI") }
        errorMsg?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

// ---------------------------------------------------------------- Settings

@Composable
private fun SettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    var nick by remember { mutableStateOf(prefs.getString("nick", "Player").orEmpty()) }
    var sens by remember { mutableFloatStateOf(prefs.getFloat("sens", 3f)) }

    ScreenScaffold("Settings", onBack) {
        OutlinedTextField(
            value = nick,
            onValueChange = {
                nick = it.take(31)
                prefs.edit().putString("nick", nick).apply()
            },
            label = { Text("Nama pemain") },
            singleLine = true,
        )
        Text("Sensitivitas: ${"%.1f".format(sens)}", fontWeight = FontWeight.Bold)
        Slider(
            value = sens,
            onValueChange = { sens = it },
            onValueChangeFinished = { prefs.edit().putFloat("sens", sens).apply() },
            valueRange = 0.5f..10f,
        )
        Text(
            "Pengaturan lain (resolusi, HUD, kontrol sentuh) menyusul setelah engine terhubung.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

// ---------------------------------------------------------------- Credits

@Composable
private fun CreditsScreen(onBack: () -> Unit) {
    ScreenScaffold("Credits", onBack) {
        Text(
            "Proyek penggemar, tidak berafiliasi dengan dan tidak didukung oleh Valve maupun Nexon. " +
                "Aset game tidak disertakan: semuanya berasal dari salinan milik pemain sendiri."
        )
        listOf(
            "Valve: GoldSrc, Half-Life, Counter-Strike",
            "Nexon: Counter-Strike Nexon / Counter-Strike Online",
            "FWGS dan kontributor: Xash3D FWGS",
            "Velaron, a1batross, dan kontributor: cs16-client",
            "Tim rehlds: ReGameDLL_CS",
            "jeefo: YaPB",
            "AMX Mod X Dev Team: AMX Mod X",
        ).forEach { Text("• $it") }
    }
}
