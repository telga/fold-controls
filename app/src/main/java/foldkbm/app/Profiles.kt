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
        val tmp = File(dir(c), "${p.id}.json.tmp")
        tmp.writeText(Core.encode(p))
        if (!tmp.renameTo(File(dir(c), "${p.id}.json"))) { tmp.delete(); throw ProfileError("could not save profile") }
        return p
    }

    fun export(c: Context, id: String): String = Core.encode(load(c, id))

    fun resetToDefault(c: Context, id: String) {
        if (id in Core.builtInIds) File(dir(c), "$id.json").writeText(Core.encode(Core.builtIn(id)))
    }

    private fun seed(c: Context) {
        Core.builtInIds.forEach { id -> File(dir(c), "$id.json").takeUnless { it.exists() }?.writeText(Core.encode(Core.builtIn(id))) }
    }

    fun launcherPackages(c: Context): List<String> =
        c.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }
}
