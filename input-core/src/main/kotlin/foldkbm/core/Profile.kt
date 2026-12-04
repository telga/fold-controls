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
    /** Width/height of the surface the layout was designed for; circle overlaps are validated at this aspect. */
    val designAspect: Float = 2f,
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
enum class Glyph {
    @SerialName("radial") RADIAL, @SerialName("jump") JUMP, @SerialName("dodge") DODGE,
    @SerialName("interact") INTERACT, @SerialName("swap") SWAP, @SerialName("map") MAP,
    @SerialName("inventory") INVENTORY, @SerialName("hero") HERO, @SerialName("trading") TRADING,
    @SerialName("close") CLOSE, @SerialName("guild") GUILD, @SerialName("mastery") MASTERY,
    @SerialName("mount") MOUNT, @SerialName("autorun") AUTORUN,
}

@Serializable
data class Sector(val label: String, val action: Action, val icon: Glyph? = null)

@Serializable
data class KeyCell(val key: String, val width: Float = 1f, val label: String? = null)

@Serializable
enum class Shape { @SerialName("rect") RECT, @SerialName("circle") CIRCLE }

/**
 * bounds = [x, y, width, height], normalized to the control surface. Higher z wins a hit test.
 * A circle is the largest circle centred in its bounds, so it stays round on any surface aspect.
 */
@Serializable
sealed class Component {
    abstract val id: String
    abstract val bounds: List<Float>
    abstract val z: Int
    open val shape: Shape get() = Shape.RECT

    @Serializable @SerialName("joystick")
    data class Joystick(
        override val id: String, override val bounds: List<Float>, override val z: Int = 0,
        val keys: Map<String, String>,
        /** Stick throw radius; without it the stick spans its bounds. */
        val radiusDp: Float? = null,
        val deadzone: Float = 0.18f,
        val hysteresisDegrees: Float = 5f,
        val floating: Boolean = true,
    ) : Component()

    @Serializable @SerialName("cameraZone")
    data class CameraZone(
        override val id: String, override val bounds: List<Float>, override val z: Int = 0,
        override val shape: Shape = Shape.RECT,
        val sensitivityX: Float = 1f, val sensitivityY: Float = 1f,
        val invertY: Boolean = false,
        val tapAction: Action? = null,
    ) : Component()

    @Serializable @SerialName("button")
    data class Button(
        override val id: String, override val bounds: List<Float>, override val z: Int = 0,
        override val shape: Shape = Shape.RECT,
        val action: Action, val label: String? = null, val icon: Glyph? = null,
    ) : Component()

    @Serializable @SerialName("radialMenu")
    data class RadialMenu(
        override val id: String, override val bounds: List<Float>, override val z: Int = 0,
        override val shape: Shape = Shape.RECT,
        val sectors: List<Sector>,
        val deadzoneDp: Float = 24f,
        val wheelRadiusDp: Float = 110f,
        val label: String? = null,
        val icon: Glyph? = null,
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
        check(p.designAspect in 0.5f..5f) { "designAspect out of range" }
        check(p.components.size in 1..MAX_COMPONENTS) { "profile needs 1..$MAX_COMPONENTS components" }
        check(p.components.map { it.id }.toSet().size == p.components.size) { "duplicate component id" }
        for (c in p.components) {
            val b = c.bounds
            check(b.size == 4 && b.all { it.isFinite() } && b[0] >= 0 && b[1] >= 0 && b[2] > 0 && b[3] > 0 &&
                b[0] + b[2] <= 1.0001f && b[1] + b[3] <= 1.0001f) { "${c.id}: bounds must be [x,y,w,h] inside 0..1" }
            // Square at the design aspect, so radii and centre distances scale together on any screen and a
            // layout validated here can never render overlapping elsewhere.
            check(c.shape != Shape.CIRCLE || kotlin.math.abs(b[2] * p.designAspect - b[3]) <= 2e-3f) { "${c.id}: circle bounds must be square at designAspect" }
            when (c) {
                is Component.Joystick -> {
                    check(c.keys.keys == setOf("up", "down", "left", "right")) { "${c.id}: joystick needs up/down/left/right" }
                    c.keys.values.forEach { Keys.code(it) }
                    check(c.deadzone in 0f..0.9f) { "${c.id}: deadzone out of range" }
                    check(c.hysteresisDegrees in 0f..20f) { "${c.id}: hysteresis out of range" }
                    check(c.radiusDp == null || c.radiusDp in 20f..200f) { "${c.id}: radiusDp out of range" }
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
                    check(c.wheelRadiusDp in 40f..240f && c.deadzoneDp < c.wheelRadiusDp) { "${c.id}: wheelRadiusDp out of range" }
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
            check(!(overlaps(a, b, p.designAspect) && a.z == b.z)) { "${a.id} overlaps ${b.id} without distinct z" }
        }
    }

    private fun checkAction(a: Action) {
        if (a.type !in setOf("key", "mouse")) throw ProfileError("action type '${a.type}' not allowed")
        val code = Keys.code(a.code)
        if ((a.type == "mouse") != (code in Keys.mouseButtons)) throw ProfileError("action '${a.code}' does not match type ${a.type}")
    }

    /** Shape-aware overlap on a surface of the given aspect (width = aspect, height = 1). */
    private fun overlaps(a: Component, b: Component, aspect: Float): Boolean {
        val ra = a.bounds.let { Rect(it[0] * aspect, it[1], (it[0] + it[2]) * aspect, it[1] + it[3]) }
        val rb = b.bounds.let { Rect(it[0] * aspect, it[1], (it[0] + it[2]) * aspect, it[1] + it[3]) }
        val eps = 1e-4f
        if (!(ra.left < rb.right - eps && rb.left < ra.right - eps && ra.top < rb.bottom - eps && rb.top < ra.bottom - eps)) return false
        val ca = a.shape == Shape.CIRCLE; val cb = b.shape == Shape.CIRCLE
        return when {
            !ca && !cb -> true
            ca && cb -> kotlin.math.hypot(ra.centerX - rb.centerX, ra.centerY - rb.centerY) < ra.inscribed + rb.inscribed - eps
            else -> {
                val (c, r) = if (ca) ra to rb else rb to ra
                val nx = c.centerX.coerceIn(r.left, r.right); val ny = c.centerY.coerceIn(r.top, r.bottom)
                kotlin.math.hypot(c.centerX - nx, c.centerY - ny) < c.inscribed - eps
            }
        }
    }

    fun builtIn(name: String): Profile =
        parse(Profiles::class.java.getResourceAsStream("/profiles/$name.json")!!.bufferedReader().readText())

    val builtInIds = listOf("gw2-casual", "desktop")
}
