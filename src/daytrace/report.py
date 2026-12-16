"""Generate daily activity reports using local LLM."""

import json
from datetime import datetime, timedelta, timezone
from pathlib import Path

from daytrace.processor import replay_file
from daytrace.sessions import SessionResult, build_sessions
from daytrace.statistics import ActivitySummary, summarize_sessions


def _format_duration(ms: int) -> str:
    """Format milliseconds as human-readable duration."""
    seconds = ms // 1000
    hours, remainder = divmod(seconds, 3600)
    minutes, secs = divmod(remainder, 60)
    if hours > 0:
        return f"{hours}小时{minutes}分钟"
    elif minutes > 0:
        return f"{minutes}分钟{secs}秒"
    else:
        return f"{secs}秒"


def generate_report_context(result: SessionResult, summary: ActivitySummary, date: str | None = None) -> str:
    """Generate a context string for LLM to summarize."""
    lines = []
    
    if date:
        lines.append(f"日期：{date}")
    
    lines.append(f"总追踪时间：{_format_duration(summary.coverage_ms)}")
    active_share = summary.active_ms / summary.coverage_ms if summary.coverage_ms else None
    lines.append(f"活跃时间：{_format_duration(summary.active_ms)}（{_percent(active_share)}）")
    lines.append(f"空闲时间：{_format_duration(summary.idle_ms)}")
    lines.append(f"锁屏时间：{_format_duration(summary.locked_ms)}")
    lines.append(f"睡眠时间：{_format_duration(summary.suspended_ms)}")
    
    if summary.applications:
        lines.append("\n应用使用情况：")
        for app in summary.applications[:10]:
            lines.append(f"- {app.app}：{_format_duration(app.duration_ms)}，{app.session_count} 次会话")
    
    # Add session timeline
    lines.append("\n活动时间线：")
    for batch in result.runs[:1]:  # Only first run for daily report
        for session in batch.sessions[:20]:  # Limit sessions
            state = session.state.value
            app = session.app or "未知"
            duration = _format_duration(session.duration_ms)
            lines.append(f"- {state}：{app}（{duration}）")
    
    return "\n".join(lines)


def _percent(share: float | None) -> str:
    return "未知" if share is None else f"{share:.1%}"


def generate_llm_prompt(context: str, language: str = "zh") -> str:
    """Generate a prompt for the LLM."""
    if language == "zh":
        return f"""请根据以下活动数据生成一份简洁的每日工作总结报告。

{context}

要求：
1. 总结今天的主要工作内容
2. 分析时间使用情况
3. 提供一两条改进建议
4. 语气友好，适合个人回顾
5. 控制在200字以内

请直接输出报告内容："""
    else:
        return f"""Based on the following activity data, generate a concise daily work summary.

{context}

Requirements:
1. Summarize today's main work activities
2. Analyze time usage
3. Provide 1-2 improvement suggestions
4. Friendly tone, suitable for personal review
5. Keep under 200 words

Please output the report directly:"""


async def call_ollama(prompt: str, model: str = "llama3.2", base_url: str = "http://localhost:11434") -> str:
    """Call local Ollama API to generate report."""
    import aiohttp
    
    url = f"{base_url}/api/generate"
    payload = {
        "model": model,
        "prompt": prompt,
        "stream": False,
    }
    
    try:
        async with aiohttp.ClientSession() as session:
            async with session.post(url, json=payload, timeout=aiohttp.ClientTimeout(total=60)) as resp:
                if resp.status == 200:
                    data = await resp.json()
                    return data.get("response", "无法生成报告")
                else:
                    return f"Ollama API 错误：{resp.status}"
    except aiohttp.ClientError as e:
        return f"无法连接 Ollama：{e}"
    except Exception as e:
        return f"生成报告失败：{e}"


def generate_daily_report(jsonl_path: Path, date: str | None = None) -> str:
    """Generate a daily report from JSONL file (sync version for CLI)."""
    try:
        replay = replay_file(jsonl_path)
        result = build_sessions(replay)
        summary = summarize_sessions(result)
        context = generate_report_context(result, summary, date)
        return context
    except Exception as e:
        return f"无法生成报告：{e}"
