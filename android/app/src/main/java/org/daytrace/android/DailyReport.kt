package org.daytrace.android

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class DailyReport(
    val summary: String,
    val suggestions: List<String>,
    val rawStats: String
)

object ReportGenerator {
    
    suspend fun generateReport(context: Context, stats: ActivityStats): DailyReport {
        val statsText = buildOldStatsText(stats)
        return generateReportWithText(context, statsText)
    }
    
    suspend fun generateReportWithText(context: Context, statsText: String): DailyReport {
        val settings = SettingsManager.getSettings(context)
        
        if (settings.apiKey.isBlank()) {
            return DailyReport(
                summary = "请先在设置中配置 API Key",
                suggestions = emptyList(),
                rawStats = statsText
            )
        }
        
        return try {
            val response = callCloudApi(
                baseUrl = settings.apiBaseUrl,
                apiKey = settings.apiKey,
                model = settings.apiModel,
                statsText = statsText
            )
            DailyReport(
                summary = response,
                suggestions = extractSuggestions(response),
                rawStats = statsText
            )
        } catch (e: Exception) {
            DailyReport(
                summary = "生成报告失败: ${e.message}",
                suggestions = emptyList(),
                rawStats = statsText
            )
        }
    }
    
    private fun buildOldStatsText(stats: ActivityStats): String {
        return """
            |总事件数: ${stats.totalEvents}
            |活跃时间: ${ActivityStatsCalculator.formatDuration(stats.activeTimeMs)}
            |应用使用:
            |${stats.topApps.take(5).joinToString("\n") { "- ${it.packageName}: ${ActivityStatsCalculator.formatDuration(it.durationMs)}" }}
        """.trimMargin()
    }
    
    private suspend fun callCloudApi(
        baseUrl: String,
        apiKey: String,
        model: String,
        statsText: String
    ): String = withContext(Dispatchers.IO) {
        val url = URL("$baseUrl/chat/completions")
        val connection = url.openConnection() as HttpURLConnection
        
        try {
            connection.requestMethod = "POST"
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $apiKey")
            connection.doOutput = true
            connection.connectTimeout = 30000
            connection.readTimeout = 60000
            
            val systemPrompt = """
                你是一个个人助理，帮助用户分析他们的数字活动记录。
                请根据用户的活动数据生成一份简洁的每日工作总结报告。
                要求：
                1. 总结今天的主要工作内容（根据应用使用情况推断）
                2. 分析时间使用情况
                3. 提供一两条改进建议
                4. 语气友好，适合个人回顾
                5. 控制在200字以内
            """.trimIndent()
            
            val payload = JSONObject().apply {
                put("model", model)
                put("messages", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", systemPrompt)
                    })
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", statsText)
                    })
                })
                put("max_tokens", 500)
                put("temperature", 0.7)
            }
            
            connection.outputStream.use { os ->
                os.write(payload.toString().toByteArray(Charsets.UTF_8))
            }
            
            val responseCode = connection.responseCode
            if (responseCode != 200) {
                val errorText = connection.errorStream?.bufferedReader()?.readText() ?: "Unknown error"
                throw Exception("API 错误 ($responseCode): ${errorText.take(100)}")
            }
            
            val response = connection.inputStream.bufferedReader().readText()
            val json = JSONObject(response)
            json.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
        } finally {
            connection.disconnect()
        }
    }
    
    private fun extractSuggestions(text: String): List<String> {
        return text.lines()
            .filter { it.contains("建议") || it.contains("可以") || it.contains("尝试") }
            .take(3)
    }
}
