package com.example.ledcontrol

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

data class SavedPattern(
    val name: String,
    val colors: List<String>, // 17 entries, LED ids 01..11
    val model: String,
    val brightHex: String,
    val speedHex: String,
    val dirHex: String, // "01" forward, "00" reverse (custom-mode convention)
    val timestamp: Long
)

data class CustomDraft(
    val index: Int, // -1 for a new pattern, otherwise index in patterns
    val name: String,
    val colors: List<String>,
    val modelIdx: Int,
    val brightness: Float,
    val speed: Float,
    val direction: Int, // 1 forward, -1 reverse
    val activeLed: Int // -1 none, else 0..16
)

data class SavedDevice(
    val address: String,
    val label: String,   // user-given name, e.g. "Base" / "Body"
    val advName: String  // name the device advertises, e.g. "632-221c1bafc0921"
)

class AppModel(private val app: Application, val scope: CoroutineScope) {

    val ble = BleManager(app, scope)

    // ---- control state (Home screen) ----
    var tab by mutableStateOf(0) // 0 single, 1 two-color, 2 colorful, 3 custom patterns
    var color1 by mutableStateOf("#0000ff")
    var color2 by mutableStateOf("#ff0000")
    var twoSlot by mutableStateOf(0) // which color the wheel edits on the Two color tab
    var singleIdx by mutableStateOf(0)
    var twoIdx by mutableStateOf(0)
    var colorfulIdx by mutableStateOf(0)
    var brightness by mutableStateOf(1f)
    var speed by mutableStateOf(1f)
    var direction by mutableStateOf(1)
    var power by mutableStateOf(true)
    var battery by mutableStateOf<Int?>(null)
    var error by mutableStateOf<String?>(null)

    // ---- custom patterns ----
    val patterns: SnapshotStateList<SavedPattern> = mutableStateListOf()
    var activePattern by mutableStateOf(-1)
    var editing by mutableStateOf<CustomDraft?>(null)

    // ---- favorite (starred + renamed) BLE devices ----
    val favorites: SnapshotStateList<SavedDevice> = mutableStateListOf()

    private val prefs = app.getSharedPreferences("led_control", Context.MODE_PRIVATE)
    private val modesByTab = listOf(SINGLE_MODES, TWO_MODES, COLORFUL_MODES)
    private val lastSent = HashMap<String, Long>()
    private val pending = HashMap<String, Job>()

    init {
        loadPatterns()
        loadFavorites()
        scope.launch {
            ble.notifications.collect { onNotify(it) }
        }
    }

    // ------------------------------------------------------------ sending

    private fun throttle(key: String, intervalMs: Long, action: () -> Unit) {
        val now = SystemClock.elapsedRealtime()
        val wait = intervalMs - (now - (lastSent[key] ?: 0L))
        if (wait <= 0) {
            lastSent[key] = now
            action()
        } else {
            pending[key]?.cancel()
            pending[key] = scope.launch {
                delay(wait)
                lastSent[key] = SystemClock.elapsedRealtime()
                action()
            }
        }
    }

    private fun sendIfOn(hex: String) {
        if (power) ble.broadcast(hex)
    }

    fun mainFrame(): String? {
        val b = Proto.levelHex(brightness)
        val s = Proto.levelHex(speed)
        if (tab == 3) {
            val p = patterns.getOrNull(activePattern) ?: return null
            return Proto.customPatternFrame(p.colors, p.model, p.brightHex, p.speedHex, p.dirHex)
        }
        val dir = if (direction == 1) "00" else "01"
        val cls = listOf("01", "02", "03")[tab]
        val model = modelValue()
        return Proto.mainFrame(cls, model, color1, color2, b, s, dir)
    }

    private fun modelValue(): String = when (tab) {
        0 -> SINGLE_MODES[singleIdx.coerceIn(0, SINGLE_MODES.lastIndex)].value
        1 -> TWO_MODES[twoIdx.coerceIn(0, TWO_MODES.lastIndex)].value
        2 -> COLORFUL_MODES[colorfulIdx.coerceIn(0, COLORFUL_MODES.lastIndex)].value
        else -> patterns.getOrNull(activePattern)?.model ?: "01"
    }

    fun sendMain() {
        if (!power) return
        mainFrame()?.let { ble.broadcast(it) }
    }

    private fun sendMainThrottled() = throttle("main", 100) { sendMain() }

    // ------------------------------------------------------------ control actions

    fun selectTab(i: Int) {
        if (tab == i) return
        tab = i
        if (i < 3) sendMain()
    }

    fun pickColor1(c: String) { color1 = c; sendMainThrottled() }
    fun pickColor2(c: String) { color2 = c; sendMainThrottled() }

    fun selectSingle(i: Int) { singleIdx = i; sendMain() }
    fun selectTwo(i: Int) { twoIdx = i; sendMain() }
    fun selectColorful(i: Int) { colorfulIdx = i; sendMain() }

    fun changeBrightness(v: Float) {
        brightness = v
        val hex = Proto.brightnessFrame(Proto.levelHex(v))
        throttle("bright", 80) { sendIfOn(hex) }
    }

    fun changeSpeed(v: Float) {
        speed = v
        val hex = Proto.speedFrame(Proto.levelHex(v))
        throttle("speed", 80) { sendIfOn(hex) }
    }

    fun toggleDirection() {
        direction = -direction
        sendIfOn(Proto.directionFrame(if (direction == 1) "00" else "01"))
    }

    fun changePower(on: Boolean) {
        power = on
        ble.broadcast(Proto.powerFrame(on))
        if (on) sendMain()
    }

    fun selectPattern(i: Int) {
        if (i !in patterns.indices) return
        activePattern = i
        tab = 3
        sendMain()
    }

    // ------------------------------------------------------------ device notifications

    private fun onNotify(hex: String) {
        val h = hex.uppercase()
        // State frame: 55 FF cmd len battery cls model c1(3) c2(3) brightness speed direction pad(2)
        if (h.length < 36 || !h.startsWith("55FF")) return
        val bat = h.substring(8, 10).toIntOrNull(16) ?: return
        val cls = h.substring(10, 12)
        val model = h.substring(12, 14)
        val c1 = Proto.grbToRgb(h.substring(14, 20))
        val c2 = Proto.grbToRgb(h.substring(20, 26))
        val br = (h.substring(26, 28).toIntOrNull(16) ?: 100).coerceIn(1, 100)
        val sp = (h.substring(28, 30).toIntOrNull(16) ?: 100).coerceIn(1, 100)
        val dir = h.substring(30, 32)

        battery = bat
        val newTab = when (cls) {
            "00" -> 0
            "01" -> 1
            else -> 2
        }
        tab = newTab
        val idx = modesByTab[newTab].indexOfFirst { it.value == model }.coerceAtLeast(0)
        when (newTab) {
            0 -> singleIdx = idx
            1 -> twoIdx = idx
            2 -> colorfulIdx = idx
        }
        color1 = c1
        color2 = c2
        brightness = br / 100f
        speed = sp / 100f
        direction = if (dir == "00") 1 else -1
    }

    // ------------------------------------------------------------ saved patterns

    private fun loadPatterns() {
        patterns.clear()
        runCatching {
            val arr = JSONArray(prefs.getString("patterns", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val cols = o.optJSONArray("colors") ?: JSONArray()
                patterns.add(
                    SavedPattern(
                        name = o.optString("name", "Pattern"),
                        colors = (0 until cols.length()).map { cols.getString(it) },
                        model = o.optString("model", "01"),
                        brightHex = o.optString("bright", "64"),
                        speedHex = o.optString("speed", "64"),
                        dirHex = o.optString("dir", "01"),
                        timestamp = o.optLong("ts", 0L)
                    )
                )
            }
        }
    }

    private fun persistPatterns() {
        val arr = JSONArray()
        patterns.forEach { p ->
            arr.put(
                JSONObject()
                    .put("name", p.name)
                    .put("colors", JSONArray(p.colors))
                    .put("model", p.model)
                    .put("bright", p.brightHex)
                    .put("speed", p.speedHex)
                    .put("dir", p.dirHex)
                    .put("ts", p.timestamp)
            )
        }
        prefs.edit().putString("patterns", arr.toString()).apply()
    }

    fun deletePattern(i: Int) {
        if (i !in patterns.indices) return
        patterns.removeAt(i)
        activePattern = when {
            activePattern == i -> -1
            activePattern > i -> activePattern - 1
            else -> activePattern
        }
        persistPatterns()
    }

    // ------------------------------------------------------------ favorite devices

    private fun loadFavorites() {
        favorites.clear()
        runCatching {
            val arr = JSONArray(prefs.getString("favorites", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val addr = o.optString("address")
                if (addr.isNotBlank()) favorites.add(SavedDevice(addr, o.optString("label"), o.optString("adv")))
            }
        }
    }

    private fun persistFavorites() {
        val arr = JSONArray()
        favorites.forEach { f ->
            arr.put(JSONObject().put("address", f.address).put("label", f.label).put("adv", f.advName))
        }
        prefs.edit().putString("favorites", arr.toString()).apply()
    }

    fun findFavorite(address: String): SavedDevice? = favorites.firstOrNull { it.address == address }
    fun isFavorite(address: String): Boolean = findFavorite(address) != null

    fun toggleFavorite(address: String, advName: String) {
        val existing = findFavorite(address)
        if (existing != null) {
            favorites.remove(existing)
        } else {
            val nm = advName.ifBlank { address }
            favorites.add(SavedDevice(address, nm, advName))
        }
        persistFavorites()
    }

    fun renameFavorite(address: String, label: String) {
        val i = favorites.indexOfFirst { it.address == address }
        if (i < 0) return
        val fallback = favorites[i].advName.ifBlank { address }
        favorites[i] = favorites[i].copy(label = label.trim().ifEmpty { fallback })
        persistFavorites()
    }

    /** Custom name if the device is a favorite, otherwise its advertised name or address. */
    fun displayName(address: String, fallback: String): String =
        findFavorite(address)?.label?.takeIf { it.isNotBlank() } ?: fallback.ifBlank { address }

    // ------------------------------------------------------------ custom LED editor

    fun openNewPattern() {
        editing = CustomDraft(-1, "", List(17) { "#000000" }, 0, 1f, 1f, 1, -1)
        // Same sequence as the mini program: clear the device buffer, then set the animation mode.
        ble.broadcast(Proto.customClearFrame())
        scope.launch {
            delay(500)
            ble.broadcast(Proto.customModelFrame(CUSTOM_MODES[0].value))
        }
    }

    fun openEditPattern(i: Int) {
        val p = patterns.getOrNull(i) ?: return
        editing = CustomDraft(
            index = i,
            name = p.name,
            colors = if (p.colors.size == 17) p.colors else List(17) { "#000000" },
            modelIdx = CUSTOM_MODES.indexOfFirst { it.value == p.model }.coerceAtLeast(0),
            brightness = ((p.brightHex.toIntOrNull(16) ?: 100) / 100f).coerceIn(0f, 1f),
            speed = ((p.speedHex.toIntOrNull(16) ?: 100) / 100f).coerceIn(0f, 1f),
            direction = if (p.dirHex == "01") 1 else -1,
            activeLed = -1
        )
    }

    fun draftSelectLed(i: Int) {
        val d = editing ?: return
        editing = d.copy(activeLed = if (d.activeLed == i) -1 else i)
    }

    fun draftSetLedColor(c: String) {
        val d = editing ?: return
        val led = d.activeLed
        if (led !in 0..16) return
        val colors = d.colors.toMutableList().also { it[led] = c }
        editing = d.copy(colors = colors)
        throttle("led$led", 90) { ble.broadcast(Proto.customLedFrame("%02X".format(led + 1), c)) }
    }

    fun draftSetModel(i: Int) {
        val d = editing ?: return
        editing = d.copy(modelIdx = i)
        ble.broadcast(Proto.customModelFrame(CUSTOM_MODES[i].value))
    }

    fun draftSetName(n: String) { editing = editing?.copy(name = n) }

    fun draftSetBrightness(v: Float) {
        val d = editing ?: return
        editing = d.copy(brightness = v)
        val hex = Proto.brightnessFrame(Proto.levelHex(v))
        throttle("draftBright", 80) { sendIfOn(hex) }
    }

    fun draftSetSpeed(v: Float) {
        val d = editing ?: return
        editing = d.copy(speed = v)
        val hex = Proto.speedFrame(Proto.levelHex(v))
        throttle("draftSpeed", 80) { sendIfOn(hex) }
    }

    fun draftToggleDirection() {
        val d = editing ?: return
        val nd = d.copy(direction = -d.direction)
        editing = nd
        sendIfOn(Proto.directionFrame(if (nd.direction == 1) "00" else "01"))
    }

    fun draftSave() {
        val d = editing ?: return
        if (d.name.isBlank()) { error = "Please enter a pattern name"; return }
        val len = d.colors.size
        val full = if (len == 17) d.colors else List(17) { d.colors.getOrElse(it) { "#000000" } }
        val p = SavedPattern(
            name = d.name.trim(),
            colors = full,
            model = CUSTOM_MODES[d.modelIdx.coerceIn(0, CUSTOM_MODES.lastIndex)].value,
            brightHex = "%02x".format((d.brightness * 100).toInt().coerceIn(1, 100)),
            speedHex = "%02x".format((d.speed * 100).toInt().coerceIn(1, 100)),
            dirHex = if (d.direction == 1) "01" else "00",
            timestamp = if (d.index in patterns.indices) patterns[d.index].timestamp else System.currentTimeMillis()
        )
        if (d.index in patterns.indices) {
            patterns[d.index] = p
            activePattern = d.index
        } else {
            patterns.add(p)
            activePattern = patterns.size - 1
        }
        persistPatterns()
        editing = null
        tab = 3
    }

    fun draftClose() { editing = null }
}
