package io.github.louscmh.senrigan.settings

import android.content.SharedPreferences

/**
 * One setting: its key in the settings store, its type and its default. Reads never fail: a
 * missing value, a value of the wrong type or an unknown enum name gives the default, and a
 * number outside the setting's range is clamped into it. All settings are declared in [Settings].
 */
sealed class Setting<T : Any>(val key: String, val default: T) {
    internal abstract fun read(p: SharedPreferences): T
    internal abstract fun write(e: SharedPreferences.Editor, value: T)

    /** [value] as it would be stored (clamped), without storing it. */
    open fun normalize(value: T): T = value

    protected inline fun <R> orDefault(p: SharedPreferences, read: () -> R): R? =
        if (!p.contains(key)) null else runCatching(read).getOrNull()
}

class BoolSetting(key: String, default: Boolean) : Setting<Boolean>(key, default) {
    override fun read(p: SharedPreferences) = orDefault(p) { p.getBoolean(key, default) } ?: default
    override fun write(e: SharedPreferences.Editor, value: Boolean) { e.putBoolean(key, value) }
}

class IntSetting(key: String, default: Int, val range: IntRange) : Setting<Int>(key, default) {
    init { require(default in range) { "$key: default $default outside $range" } }
    override fun normalize(value: Int) = value.coerceIn(range)
    override fun read(p: SharedPreferences) = normalize(orDefault(p) { p.getInt(key, default) } ?: default)
    override fun write(e: SharedPreferences.Editor, value: Int) { e.putInt(key, normalize(value)) }
}

class FloatSetting(key: String, default: Float, val range: ClosedFloatingPointRange<Float>) : Setting<Float>(key, default) {
    init { require(default in range) { "$key: default $default outside $range" } }
    override fun normalize(value: Float) = if (value.isNaN()) default else value.coerceIn(range)
    override fun read(p: SharedPreferences) = normalize(orDefault(p) { p.getFloat(key, default) } ?: default)
    override fun write(e: SharedPreferences.Editor, value: Float) { e.putFloat(key, normalize(value)) }
}

class StringSetting(key: String, default: String) : Setting<String>(key, default) {
    override fun read(p: SharedPreferences) = orDefault(p) { p.getString(key, default) } ?: default
    override fun write(e: SharedPreferences.Editor, value: String) { e.putString(key, value) }
}

class StringSetSetting(key: String, default: Set<String>) : Setting<Set<String>>(key, default) {
    // getStringSet returns the store's own set: copy it, never hand it out.
    override fun read(p: SharedPreferences) = orDefault(p) { p.getStringSet(key, default)?.toSet() } ?: default
    override fun write(e: SharedPreferences.Editor, value: Set<String>) { e.putStringSet(key, value.toSet()) }
}

/** Stored by name, so reordering or adding constants never changes a saved choice. */
class EnumSetting<E : Enum<E>>(key: String, default: E, private val values: List<E>) : Setting<E>(key, default) {
    override fun read(p: SharedPreferences): E {
        val name = orDefault(p) { p.getString(key, null) } ?: return default
        return values.firstOrNull { it.name == name } ?: default
    }
    override fun write(e: SharedPreferences.Editor, value: E) { e.putString(key, value.name) }
}

/** `enumSetting("k", Foo.A)`: the enum's values without repeating its type. */
inline fun <reified E : Enum<E>> enumSetting(key: String, default: E) = EnumSetting(key, default, enumValues<E>().toList())
