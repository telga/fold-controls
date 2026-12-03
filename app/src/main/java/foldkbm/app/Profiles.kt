package foldkbm.app

import android.content.Context
import android.content.Intent
import foldkbm.core.Profile
import foldkbm.core.ProfileError
import foldkbm.core.Profiles as Core
import java.io.File

/**
 * Local profile storage: one validated JSON file per profile in app-private storage plus the selected id.
 * Built-ins are seeded as editable copies. Only settings persist, never key state.
 */
object Profiles {
    private fun dir(c: Context) = File(c.filesDir, "profiles").apply { mkdirs() }
    private fun prefs(c: Context) = c.getSharedPreferences("fold", Context.MODE_PRIVATE)

    fun ids(c: Context): List<String> {
        seed(c)
        return dir(c).listFiles { f -> f.extension == "json" }.orEmpty().map { it.nameWithoutExtension }.sorted()
    }

    fun load(c: Context, id: String): Profile {
        seed(c)
        val f = File(dir(c), "$id.json")
        return runCatching { Core.parse(f.readText()) }.getOrElse { Core.builtIn(if (id in Core.builtInIds) id else Core.builtInIds[0]) }
    }

    fun selectedId(c: Context): String = prefs(c).getString("selected", null)?.takeIf { it in ids(c) } ?: Core.builtInIds[0]

    fun select(c: Context, id: String) { prefs(c).edit().putString("selected", id).apply() }

    fun current(c: Context): Profile = load(c, selectedId(c))

    /** Validates fully before writing, so a bad import never replaces a working profile (T15). */
    fun import(c: Context, text: String): Profile {
        val p = Core.parse(text)
        writeAtomic(File(dir(c), "${p.id}.json"), Core.encode(p))
        return p
    }

    fun export(c: Context, id: String): String = Core.encode(load(c, id))

    fun resetToDefault(c: Context, id: String) {
        if (id !in Core.builtInIds) return
        val bundled = Core.encode(Core.builtIn(id))
        writeAtomic(File(dir(c), "$id.json"), bundled)
        prefs(c).edit().putString("seeded:$id", sha(bundled)).apply()
    }

    /**
     * Seeds built-ins and refreshes stale copies when an app update ships a new built-in. The stored copy is
     * remembered by a SHA-256 of what we last wrote: if the file still matches it, the user never touched it
     * and it is replaced; if not, it is theirs and left alone. A copy from a build that predates this record
     * is replaced only after its raw bytes are kept in `<id>.json.bak`, unless it equals the built-in.
     */
    private fun seed(c: Context) {
        val p = prefs(c)
        Core.builtInIds.forEach { id ->
            val f = File(dir(c), "$id.json")
            val bundled = Core.encode(Core.builtIn(id))
            val current = runCatching { f.readText() }.getOrNull()
            val key = "seeded:$id"
            val ours = when {
                current == null -> true
                p.contains(key) -> sha(current) == p.getString(key, null)
                runCatching { Core.parse(current) == Core.builtIn(id) }.getOrDefault(false) -> true
                else -> { File(dir(c), "$id.json.bak").writeText(current); true }
            }
            if (ours && current != bundled) writeAtomic(f, bundled)
            if (ours) p.edit().putString(key, sha(bundled)).apply()
        }
    }

    private fun sha(s: String) = java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun writeAtomic(f: File, text: String) {
        val tmp = File(f.parentFile, "${f.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { tmp.delete(); throw ProfileError("could not save ${f.name}") }
    }

    fun launcherPackages(c: Context): List<String> =
        c.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }
}
