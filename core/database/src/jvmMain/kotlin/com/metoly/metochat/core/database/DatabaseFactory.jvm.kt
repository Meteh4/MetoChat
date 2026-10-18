@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database

import androidx.room3.Room
import androidx.room3.RoomDatabase

internal actual fun metoDatabaseBuilder(path: String): RoomDatabase.Builder<MetoDatabase> =
    Room.databaseBuilder<MetoDatabase>(name = path, factory = { MetoDatabaseConstructor.initialize() })
