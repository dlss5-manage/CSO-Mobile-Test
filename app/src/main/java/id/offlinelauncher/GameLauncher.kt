package id.offlinelauncher

import android.content.Context
import java.io.File
import java.util.Locale

enum class GameMode(val label: String, val cfg: String) {
    BASIC("Basic", "mode_basic.cfg"),
    DEATHMATCH("Deathmatch", "mode_dm.cfg"),
    TEAM_DEATHMATCH("Team Deathmatch", "mode_tdm.cfg"),
    ZOMBIE_HERO("Zombie Hero", "mode_zombie_hero.cfg"),
    ZOMBIE_Z("Zombie Z", "mode_zombie_z.cfg"),
}

enum class BotLevel(val label: String, val value: Int) {
    EASY("Mudah", 0),
    NORMAL("Normal", 1),
    HARD("Sulit", 2),
    EXPERT("Expert", 3),
}

data class LaunchConfig(
    val mode: GameMode,
    val map: String,
    val bots: Int,
    val level: BotLevel,
)

/**
 * Titik sambung ke engine (Xash3D FWGS). Implementasikan di APK engine hasil fork:
 * terima [args] lalu jalankan engine dengan [baseDir] sebagai direktori dasar game.
 */
interface EngineBridge {
    fun start(context: Context, baseDir: File, args: List<String>)
}

object GameLauncher {

    /** Nama folder game di dalam base dir. Sesuaikan dengan struktur folder instalasimu. */
    const val GAME_DIR = "cstrike"

    /** Diisi saat engine sudah terhubung. Selama null, tombol Mulai hanya menampilkan argumennya. */
    var bridge: EngineBridge? = null

    /** Nama map (.bsp) yang ada di hasil impor. */
    fun findMaps(context: Context): List<String> =
        BaseFileImporter.baseDir(context)
            .walkTopDown()
            .maxDepth(5)
            .filter { it.isFile && it.extension.equals("bsp", ignoreCase = true) }
            .map { it.nameWithoutExtension }
            .distinct()
            .sorted()
            .toList()

    /**
     * Argumen untuk engine. File mode_*.cfg adalah tempat logika tiap mode
     * (plugin AMXX, respawn, skor tim, senjata gratis, dst.) diaktifkan.
     */
    fun buildArgs(c: LaunchConfig): List<String> = listOf(
        "-game", GAME_DIR,
        "+exec", "launcher.cfg",
        "+exec", c.mode.cfg,
        "+bot_quota", c.bots.toString(),
        "+bot_difficulty", c.level.value.toString(),
        "+map", c.map,
    )

    /** Sukses → daftar argumen yang dipakai. Gagal → pesan (mis. engine belum terhubung). */
    fun start(
        context: Context,
        c: LaunchConfig,
        nick: String,
        sensitivity: Float,
    ): Result<List<String>> = runCatching {
        writeUserConfig(context, nick, sensitivity)
        val args = buildArgs(c)
        val b = bridge
            ?: error("Engine belum terhubung. Argumen yang akan dipakai: ${args.joinToString(" ")}")
        b.start(context, BaseFileImporter.baseDir(context), args)
        args
    }

    private fun writeUserConfig(context: Context, nick: String, sensitivity: Float) {
        val dir = File(BaseFileImporter.baseDir(context), GAME_DIR).apply { mkdirs() }
        // Bersihkan nama agar tidak bisa menyisipkan perintah ke dalam cfg.
        val safeNick = nick
            .filter { it.isLetterOrDigit() || it in " _-." }
            .take(31)
            .ifBlank { "Player" }
        File(dir, "launcher.cfg").writeText(
            "name \"$safeNick\"\n" +
                "sensitivity ${String.format(Locale.US, "%.2f", sensitivity)}\n"
        )
    }
}
