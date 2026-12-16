package org.daytrace.android

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
        val statsText = buildStatsText(stats)
        val settings = SettingsManager.getSettings(context)
        
        return try {
            val llmSummary = callOllama(settings.ollamaBaseUrl, settings.ollamaModel, statsText)
            DailyReport(
                summary = llmSummary,
                suggestions = extractSuggestions(llmSummary),
                rawStats = statsText
            )
        } catch (e: Exception) {
            DailyReport(
                summary = "无法连接 AI 服务 (${settings.ollamaBaseUrl})，请在设置中检查配置。错误: ${e.message}",
                suggestions = emptyList(),
                rawStats = statsText
            )
        }
    }
    
    private fun buildStatsText(stats: ActivityStats): String {
        return """
            |总事件数: ${stats.totalEvents}
            |活跃时间: ${ActivityStatsCalculator.formatDuration(stats.activeTimeMs)}
            |应用使用:
            |${stats.topApps.take(5).joinToString("\n") { "- ${it.packageName}: ${it.eventCount} 次" }}
        """.trimMargin()
    }
    
    private suspend fun callOllama(baseUrl: String, model: String, statsText: String): String = withContext(Dispatchers.IO) {
        val url = URL("$baseUrl/api/generate")
        val connection = url.openConnection() as HttpURLConnection
        
        try {
            connection.requestMethod = "POST"
            connection.setRequestProperty("Content-Type", "application/json")
            connection.doOutput = true
            connection.connectTimeout = 30000
            connection.readTimeout = 60000
            
            val prompt = """
                请根据以下活动数据生成一份简洁的每日工作总结报告。
                
                $statsText
                
                要求：
                1. 总结今天的主要工作内容
                2. 分析时间使用情况
                3. 提供一两条改进建议
                4. 语气友好，适合个人回顾
                5. 控制在200字以内
            """.trimIndent()
            
            val payload = JSONObject().apply {
                put("model", model)
                put("prompt", prompt)
                put("stream", false)
            }
            
            connection.outputStream.use { os ->
                os.write(payload.toString().toByteArray(Charsets.UTF_8))
            }
            
            val response = connection.inputStream.bufferedReader().readText()
            val json = JSONObject(response)
            json.getString("response")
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
