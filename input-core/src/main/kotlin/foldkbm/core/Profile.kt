package foldkbm.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

class ProfileError(message: String) : Exception(message)

@Serializable
data class Profile(
    val schemaVersion: Int,
    val id: String,
    val name: String,
    val mode: Mode,
    val target: Target = Target(),
    val components: List<Component>,
) {
    @Serializable
    enum class Mode { @SerialName("gaming") GAMING, @SerialName("desktop") DESKTOP }

    @Serializable
    data class Target(val packageName: String? = null)
}

@Serializable
data class Action(val type: String, val code: String) {
    val keyCode: Int get() = Keys.code(code)
}

@Serializable
data class Sector(val label: String, val action: Action)

@Serializable
data class KeyCell(val key: String, val width: Float = 1f, val label: String? = null)

/** bounds = [x, y, width, height], normalized to the control surface. Higher z wins a hit test. */
@Serializable
sealed class Component {
    abstract val id: String
    abstract val bounds: List<Float>
    abstract val z: Int

    @Serializable @SerialName("joystick")
    data class Joystick(
        override val id: String, override val bounds: List<Float>, override val z: Int = 0,
        val keys: Map<String, String>,
        val deadzone: Float = 0.18f,
        val hysteresisDegrees: Float = 5f,
        val floating: Boolean = true,
    ) : Component()

    @Serializable @SerialName("cameraZone")
    data class CameraZone(
        override val id: String, override val bounds: List<Float>, override val z: Int = 0,
        val sensitivityX: Float = 1f, val sensitivityY: Float = 1f,
        val invertY: Boolean = false,
        val tapAction: Action? = null,
    ) : Component()

    @Serializable @SerialName("button")
    data class Button(
        override val id: String, override val bounds: List<Float>, override val z: Int = 0,
        val action: Action, val label: String? = null,
    ) : Component()

    @Serializable @SerialName("radialMenu")
    data class RadialMenu(
        override val id: String, override val bounds: List<Float>, override val z: Int = 0,
        val sectors: List<Sector>,
        val deadzoneDp: Float = 24f,
        val label: String? = null,
    ) : Component()

    @Serializable @SerialName("keyboard")
    data class Keyboard(
        override val id: String, override val bounds: List<Float>, override val z: Int = 0,
        val rows: List<List<KeyCell>>,
    ) : Component()

    @Serializable @SerialName("trackpad")
    data class Trackpad(
        override val id: String, override val bounds: List<Float>, override val z: Int = 0,
        val sensitivity: Float = 1.5f,
        val tapToClick: Boolean = true,
    ) : Component()
}

object Profiles {
    const val SCHEMA_VERSION = 1
    const val MAX_BYTES = 256 * 1024
    private const val MAX_COMPONENTS = 200

    private val json = Json { ignoreUnknownKeys = false; encodeDefaults = true; prettyPrint = true; classDiscriminator = "type" }

    /** Parses and fully validates; throws ProfileError on anything unsafe. Never returns a half-valid profile. */
    fun parse(text: String): Profile {
        if (text.toByteArray().size > MAX_BYTES) throw ProfileError("profile larger than $MAX_BYTES bytes")
        val profile = try {
            json.decodeFromString(Profile.serializer(), migrate(text))
        } catch (e: ProfileError) {
            throw e
        } catch (e: Exception) {
            throw ProfileError("malformed profile: ${e.message?.lineSequence()?.first()}")
        }
        validate(profile)
        return profile
    }

    fun encode(profile: Profile): String = json.encodeToString(Profile.serializer(), profile)

    /** Only schema 1 exists; later versions add their upgrade steps here in order. */
    private fun migrate(text: String): String {
        val version = Json.parseToJsonElement(text).let { (it as? kotlinx.serialization.json.JsonObject)?.get("schemaVersion") }
            ?.toString()?.toIntOrNull() ?: throw ProfileError("missing schemaVersion")
        if (version != SCHEMA_VERSION) throw ProfileError("unsupported schemaVersion $version")
        return text
    }

    fun validate(p: Profile) {
        fun check(ok: Boolean, msg: () -> String) { if (!ok) throw ProfileError(msg()) }
        check(Regex("[a-z0-9-]{1,40}").matches(p.id)) { "bad profile id '${p.id}'" }
        check(p.name.isNotBlank() && p.name.length <= 60) { "bad profile name" }
        check(p.components.size in 1..MAX_COMPONENTS) { "profile needs 1..$MAX_COMPONENTS components" }
        check(p.components.map { it.id }.toSet().size == p.components.size) { "duplicate component id" }
        for (c in p.components) {
            val b = c.bounds
            check(b.size == 4 && b.all { it.isFinite() } && b[0] >= 0 && b[1] >= 0 && b[2] > 0 && b[3] > 0 &&
                b[0] + b[2] <= 1.0001f && b[1] + b[3] <= 1.0001f) { "${c.id}: bounds must be [x,y,w,h] inside 0..1" }
            when (c) {
                is Component.Joystick -> {
                    check(c.keys.keys == setOf("up", "down", "left", "right")) { "${c.id}: joystick needs up/down/left/right" }
                    c.keys.values.forEach { Keys.code(it) }
                    check(c.deadzone in 0f..0.9f) { "${c.id}: deadzone out of range" }
                    check(c.hysteresisDegrees in 0f..20f) { "${c.id}: hysteresis out of range" }
                }
                is Component.CameraZone -> {
                    check(c.sensitivityX in 0.05f..10f && c.sensitivityY in 0.05f..10f) { "${c.id}: sensitivity out of range" }
                    c.tapAction?.let(::checkAction)
                }
                is Component.Button -> checkAction(c.action)
                is Component.RadialMenu -> {
                    check(c.sectors.size in 2..8) { "${c.id}: radial menu needs 2..8 sectors" }
                    c.sectors.forEach { checkAction(it.action) }
                    check(c.deadzoneDp in 8f..120f) { "${c.id}: deadzone out of range" }
                }
                is Component.Keyboard -> {
                    check(c.rows.isNotEmpty() && c.rows.all { it.isNotEmpty() }) { "${c.id}: empty keyboard row" }
                    c.rows.flatten().forEach { Keys.code(it.key); check(it.width in 0.25f..10f) { "${c.id}: bad key width" } }
                }
                is Component.Trackpad -> check(c.sensitivity in 0.05f..10f) { "${c.id}: sensitivity out of range" }
            }
        }
        // Overlap is allowed only with an explicit z-order between the two components.
        for ((i, a) in p.components.withIndex()) for (b in p.components.drop(i + 1)) {
            check(!(overlaps(a.bounds, b.bounds) && a.z == b.z)) { "${a.id} overlaps ${b.id} without distinct z" }
        }
    }

    private fun checkAction(a: Action) {
        if (a.type !in setOf("key", "mouse")) throw ProfileError("action type '${a.type}' not allowed")
        val code = Keys.code(a.code)
        if ((a.type == "mouse") != (code in Keys.mouseButtons)) throw ProfileError("action '${a.code}' does not match type ${a.type}")
    }

    private fun overlaps(a: List<Float>, b: List<Float>) =
        a[0] < b[0] + b[2] - 1e-4f && b[0] < a[0] + a[2] - 1e-4f && a[1] < b[1] + b[3] - 1e-4f && b[1] < a[1] + a[3] - 1e-4f

    fun builtIn(name: String): Profile =
        parse(Profiles::class.java.getResourceAsStream("/profiles/$name.json")!!.bufferedReader().readText())

    val builtInIds = listOf("gw2-casual", "desktop")
}
