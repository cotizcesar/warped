package com.warped.data.local.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "user_memories",
    indices = [Index(value = ["memory_key"], unique = true)],
)
data class UserMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "memory_key") val memoryKey: String,
    @ColumnInfo(name = "fact") val fact: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
