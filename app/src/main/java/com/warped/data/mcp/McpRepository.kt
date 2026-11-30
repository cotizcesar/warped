package com.warped.data.mcp

import com.warped.data.local.db.dao.McpServerDao
import com.warped.data.local.db.entity.McpServerEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class ResolvedMcpTool(
    val fullName: String,
    val serverId: Long,
    val serverName: String,
    val serverUrl: String,
    val authHeader: String?,
    val remoteToolName: String,
    val description: String,
    val inputSchemaJson: String,
)

/**
 * Manages persisted MCP servers, dynamic tool discovery, deterministic namespacing
 * (`mcp__<serverSlug>__<toolName>`), and lookup for `ToolRegistry` & `UnifiedToolExecutor`.
 */
@Singleton
class McpRepository @Inject constructor(
    private val dao: McpServerDao,
    private val client: McpClient,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val listSerializer = ListSerializer(McpToolDescriptor.serializer())

    fun observeServers(): Flow<List<McpServerEntity>> = dao.observeAll()

    suspend fun addServer(name: String, url: String, authHeader: String?): Result<Long> {
        val cleanName = name.trim().take(48)
        val cleanUrl = url.trim()
        if (cleanName.isEmpty()) return Result.failure(IllegalArgumentException("Name is required"))
        if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
            return Result.failure(IllegalArgumentException("URL must start with http:// or https://"))
        }
        val id = dao.insert(
            McpServerEntity(
                name = cleanName,
                url = cleanUrl,
                authHeader = authHeader?.trim()?.takeIf { it.isNotEmpty() },
                enabled = true,
            ),
        )
        val syncResult = syncServer(id)
        return syncResult.fold(
            onSuccess = { Result.success(id) },
            onFailure = { err -> Result.failure(IllegalStateException("Saved server, but sync failed: ${err.message ?: "unreachable"}")) },
        )
    }

    suspend fun syncServer(id: Long): Result<List<McpToolDescriptor>> {
        val server = dao.getById(id)
            ?: return Result.failure(IllegalArgumentException("MCP server not found"))
        val discovered = client.discoverTools(server.url, server.authHeader)
        discovered.onSuccess { tools ->
            val encoded = json.encodeToString(listSerializer, tools)
            dao.updateCachedTools(id, encoded, System.currentTimeMillis())
        }
        return discovered
    }

    suspend fun setEnabled(id: Long, enabled: Boolean) = dao.setEnabled(id, enabled)

    suspend fun deleteServer(id: Long) = dao.deleteById(id)

    suspend fun getEnabledTools(): List<ResolvedMcpTool> {
        val servers = dao.getEnabled()
        val slugCounts = servers.groupingBy { slugify(it.name, it.id) }.eachCount()
        return servers.flatMap { server ->
            val rawSlug = slugify(server.name, server.id)
            val slug = if ((slugCounts[rawSlug] ?: 0) > 1) "${rawSlug}_${server.id}" else rawSlug
            decodeTools(server.cachedToolsJson).map { tool ->
                val fullName = "${MCP_PREFIX}${slug}__${sanitizeToolName(tool.name)}"
                ResolvedMcpTool(
                    fullName = fullName,
                    serverId = server.id,
                    serverName = server.name,
                    serverUrl = server.url,
                    authHeader = server.authHeader,
                    remoteToolName = tool.name,
                    description = "[MCP: ${server.name}] ${tool.description.ifBlank { tool.name }}",
                    inputSchemaJson = tool.inputSchemaJson,
                )
            }
        }
    }

    suspend fun callResolvedTool(
        fullName: String,
        arguments: Map<String, Any?>,
    ): Result<String> {
        val tool = getEnabledTools().firstOrNull { it.fullName == fullName }
            ?: return Result.failure(IllegalArgumentException("MCP tool '$fullName' not found or disabled."))
        return client.callTool(tool.serverUrl, tool.authHeader, tool.remoteToolName, arguments)
    }

    fun decodeTools(rawJson: String): List<McpToolDescriptor> = runCatching {
        json.decodeFromString(listSerializer, rawJson)
    }.getOrDefault(emptyList())

    companion object {
        const val MCP_PREFIX = "mcp__"

        fun isMcpToolName(name: String): Boolean = name.startsWith(MCP_PREFIX)

        internal fun slugify(name: String, id: Long): String {
            val base = name.lowercase(Locale.US)
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
                .take(18)
            return base.ifEmpty { "srv_$id" }
        }

        internal fun sanitizeToolName(name: String): String =
            name.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(40)
    }
}
