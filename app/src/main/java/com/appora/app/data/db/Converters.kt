package com.appora.app.data.db

import androidx.room.Room
import androidx.room.TypeConverter

/** Room converters for simple list columns. The delimiter is a control character that cannot
 * appear in App Store metadata, so no escaping is required. */
class Converters {
    @TypeConverter
    fun fromStringList(value: List<String>): String = value.joinToString("\u0001")

    @TypeConverter
    fun toStringList(value: String): List<String> =
        if (value.isEmpty()) emptyList() else value.split("\u0001")
}
