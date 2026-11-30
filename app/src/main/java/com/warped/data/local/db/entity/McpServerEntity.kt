package com.warped.data.local.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "mcp_servers",
    indices = [Index(value = ["url"], unique = true)],
)
data class McpServerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "url") val url: String,
    @ColumnInfo(name = "auth_header") val authHeader: String? = null,
    @ColumnInfo(name = "enabled") val enabled: Boolean = true,
    @ColumnInfo(name = "cached_tools_json") val cachedToolsJson: String = "[]",
    @ColumnInfo(name = "last_synced_at") val lastSyncedAt: Long = 0L,
)
