package com.appora.app.data.plist

/** A parsed property-list value. Only the subset needed for IPA metadata is modelled. */
sealed class PlistValue {
    data class StringValue(val value: String) : PlistValue()
    data class IntegerValue(val value: Long) : PlistValue()
    data class RealValue(val value: Double) : PlistValue()
    data class BooleanValue(val value: Boolean) : PlistValue()
    data class DataValue(val value: ByteArray) : PlistValue()
    data class ArrayValue(val items: List<PlistValue>) : PlistValue()
    data class DictValue(val entries: Map<String, PlistValue>) : PlistValue()
    data object NullValue : PlistValue()

    fun string(): String? = (this as? StringValue)?.value
        ?: (this as? IntegerValue)?.value?.toString()
        ?: (this as? RealValue)?.value?.toString()

    fun long(): Long? = when (this) {
        is IntegerValue -> value
        is StringValue -> value.toLongOrNull()
        is RealValue -> value.toLong()
        else -> null
    }

    fun bool(): Boolean? = (this as? BooleanValue)?.value ?: (this as? StringValue)?.value?.let {
        it.equals("true", ignoreCase = true) || it == "1"
    }

    fun array(): List<PlistValue> = (this as? ArrayValue)?.items ?: emptyList()

    fun dict(): Map<String, PlistValue> = (this as? DictValue)?.entries ?: emptyMap()

    fun strings(): List<String> = array().mapNotNull { it.string() }
}

fun Map<String, PlistValue>.string(key: String): String? = this[key]?.string()
fun Map<String, PlistValue>.long(key: String): Long? = this[key]?.long()
fun Map<String, PlistValue>.bool(key: String): Boolean? = this[key]?.bool()
fun Map<String, PlistValue>.strings(key: String): List<String> = this[key]?.strings() ?: emptyList()
