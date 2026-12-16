"""DayTrace console entry point and offline text report."""

import argparse
import sys
from collections import Counter
from pathlib import Path

from daytrace.processor import replay_file
from daytrace.sessions import SessionResult, build_sessions
from daytrace.state import Activity
from daytrace.statistics import ActivitySummary, summarize_sessions
from daytrace.migrate import migrate_jsonl_to_sqlite
from daytrace.report import generate_daily_report, generate_llm_prompt, call_ollama
from datetime import datetime, timedelta, timezone


def _percent(share: float | None) -> str:
    return "n/a" if share is None else f"{share:.2%}"


def _format_duration(ms: int) -> str:
    """Format milliseconds as human-readable duration."""
    seconds = ms // 1000
    hours, remainder = divmod(seconds, 3600)
    minutes, secs = divmod(remainder, 60)
    if hours > 0:
        return f"{hours}h {minutes}m"
    elif minutes > 0:
        return f"{minutes}m {secs}s"
    else:
        return f"{secs}s"


def _print_timeline(result: SessionResult, show_titles: bool, local_tz: timezone | None = None) -> None:
    """Print a visual timeline of activity sessions."""
    tz = local_tz or timezone.utc
    
    print("\nDaily Timeline")
    print("=" * 60)
    
    # Group sessions by hour
    for batch in result.runs:
        run = batch.run
        if not run.started:
            continue
        
        # Get run start time for elapsed to wall-clock conversion
        try:
            run_start = datetime.fromisoformat(run.started.timestamp.replace("Z", "+00:00"))
        except (ValueError, AttributeError):
            run_start = None
        
        print(f"\nRun {run.run_id[:8]}")
        print("-" * 40)
        
        for session in batch.sessions:
            # Calculate wall-clock times
            if run_start:
                start_time = run_start + timedelta(milliseconds=session.start_elapsed_ms)
                end_time = run_start + timedelta(milliseconds=session.end_elapsed_ms)
                time_str = f"{start_time.strftime('%H:%M')} - {end_time.strftime('%H:%M')}"
            else:
                time_str = f"+{session.start_elapsed_ms}ms"
            
            # Format session info
            duration = _format_duration(session.duration_ms)
            state = session.state.value
            app = session.app or "-"
            quality = ",".join(sorted(session.quality_flags)) or "ok"
            
            # Visual bar (1 char per 5 minutes)
            bar_len = max(1, session.duration_ms // (5 * 60 * 1000))
            bar_len = min(bar_len, 40)  # Cap at 40 chars
            bar_char = {"ACTIVE": "█", "IDLE": "░", "LOCKED": "▒", "SUSPENDED": "▓", "UNKNOWN": "?"}.get(state, "?")
            bar = bar_char * bar_len
            
            line = f"{time_str:15} {bar} {state:8} {duration:>8} {app}"
            if show_titles and session.title:
                line += f" {session.title!r}"
            if quality != "ok":
                line += f" [{quality}]"
            print(line)


def _print_daily_summary(result: SessionResult, summary: ActivitySummary) -> None:
    """Print a summary of the day's activity."""
    print("\nDaily Summary")
    print("=" * 60)
    
    total_time = _format_duration(summary.coverage_ms)
    active_time = _format_duration(summary.active_ms)
    idle_time = _format_duration(summary.idle_ms)
    
    print(f"Total tracked: {total_time}")
    print(f"Active: {active_time} ({_percent(summary.active_share)})")
    print(f"Idle: {idle_time} ({_percent(summary.idle_share)})")
    print(f"Locked: {_format_duration(summary.locked_ms)}")
    print(f"Suspended: {_format_duration(summary.suspended_ms)}")
    print(f"Unknown: {_format_duration(summary.unknown_ms)}")
    
    if summary.applications:
        print("\nTop Applications by Active Time")
        print("-" * 40)
        for i, app in enumerate(summary.applications[:5], 1):
            duration = _format_duration(app.duration_ms)
            print(f"{i}. {app.app}: {duration} ({_percent(app.active_share)})")


def _print_summary(result: SessionResult, summary: ActivitySummary) -> None:
    stopped = sum(batch.run.normal_stop for batch in result.runs)
    print("Overview")
    print(f"Runs: {summary.run_count} (normal: {stopped}, open: {summary.run_count - stopped})")
    print(f"Sessions: {summary.session_count}")
    print(f"Coverage: {summary.coverage_ms} ms")
    print(f"Classified: {summary.classified_ms} ms ({_percent(summary.classified_share)} of coverage)")
    if not summary.coverage_ms:
        print("No computable activity coverage.")

    print("\nActivity States")
    print("state\tduration_ms\tcoverage_share")
    for state, duration in (
        (Activity.ACTIVE, summary.active_ms), (Activity.IDLE, summary.idle_ms),
        (Activity.LOCKED, summary.locked_ms), (Activity.SUSPENDED, summary.suspended_ms),
        (Activity.UNKNOWN, summary.unknown_ms),
    ):
        share = duration / summary.coverage_ms if summary.coverage_ms else None
        print(state.value, duration, _percent(share), sep="\t")

    print("\nApplications")
    print("app\tduration_ms\tactive_share\tsessions")
    for app in summary.applications:
        # repr keeps printable Unicode readable and escapes terminal controls.
        print(repr(app.app), app.duration_ms, _percent(app.active_share), app.session_count, sep="\t")
    if not summary.applications:
        print("No ACTIVE applications.")

    print("\nData Quality")
    print(f"Gaps: {sum(len(batch.run.gaps) for batch in result.runs)} "
          f"(unbounded: {len(summary.unbounded_gaps)})")
    print(f"Runs with clock anomalies: {sum(batch.run.clock_anomaly for batch in result.runs)}")
    counts = Counter(issue.code for issue in summary.diagnostics)
    if counts:
        print("diagnostic\tcount")
        for code, count in sorted(counts.items()):
            print(code, count, sep="\t")
        print("Missing time outside reliable bounds is unquantifiable.")
    else:
        print("Diagnostics: none")


def _print_sessions(result: SessionResult, show_titles: bool) -> None:
    print("\nSessions")
    for batch in result.runs:
        run = batch.run
        cutoff = run.cutoff.elapsed_ms if run.cutoff else "n/a"
        print(f"Run {run.run_id} ({'normal' if run.normal_stop else 'open'}, cutoff_elapsed_ms={cutoff})")
        header = "start_elapsed_ms\tend_elapsed_ms\tduration_ms\tstate\tapp\tquality_flags"
        print(header + ("\ttitle" if show_titles else ""))
        for session in batch.sessions:
            fields = [str(session.start_elapsed_ms), str(session.end_elapsed_ms), str(session.duration_ms),
                      session.state.value, repr(session.app) if session.app is not None else "-",
                      ",".join(sorted(session.quality_flags)) or "-"]
            if show_titles:
                fields.append(repr(session.title) if session.title is not None else "-")
            print("\t".join(fields))


class _ReplayParser(argparse.ArgumentParser):
    def error(self, message: str) -> None:
        # argparse may quote an unrecognized user-supplied argument in its error.
        super().error(repr(message)[1:-1])


def _replay(args: list[str]) -> int:
    parser = _ReplayParser(prog="daytrace replay", allow_abbrev=False,
                           description="Analyze a local DayTrace JSONL file offline.")
    parser.add_argument("--input", type=Path, required=True, metavar="FILE", help="read this local JSONL file")
    parser.add_argument("--sessions", action="store_true", help="list activity sessions grouped by run")
    parser.add_argument("--show-titles", action="store_true", help="include ACTIVE titles in --sessions output")
    options = parser.parse_args(args)
    if options.show_titles and not options.sessions:
        parser.error("--show-titles requires --sessions")

    try:
        replay = replay_file(options.input)
        result = build_sessions(replay)
        summary = summarize_sessions(result)
        _print_summary(result, summary)
        if options.sessions:
            _print_sessions(result, options.show_titles)
    except OSError:
        print("DayTrace replay I/O error. Check the input is a readable regular file and output is writable.",
              file=sys.stderr)
        return 1
    except Exception:
        # Keep unexpected backend exceptions and their input data out of terminal diagnostics.
        print("DayTrace could not complete offline analysis.", file=sys.stderr)
        return 1
    return 0


def _timeline(args: list[str]) -> int:
    parser = _ReplayParser(prog="daytrace timeline", allow_abbrev=False,
                           description="Show a visual timeline of daily activity.")
    parser.add_argument("--input", type=Path, required=True, metavar="FILE", help="read this local JSONL file")
    parser.add_argument("--show-titles", action="store_true", help="include ACTIVE titles in timeline")
    options = parser.parse_args(args)

    try:
        replay = replay_file(options.input)
        result = build_sessions(replay)
        summary = summarize_sessions(result)
        _print_daily_summary(result, summary)
        _print_timeline(result, options.show_titles)
    except OSError:
        print("DayTrace timeline I/O error. Check the input is a readable regular file.",
              file=sys.stderr)
        return 1
    except Exception:
        print("DayTrace could not generate timeline.", file=sys.stderr)
        return 1
    return 0


def _export(args: list[str]) -> int:
    parser = _ReplayParser(prog="daytrace export", allow_abbrev=False,
                           description="Export JSONL events to SQLite database.")
    parser.add_argument("--input", type=Path, required=True, metavar="FILE", help="JSONL input file")
    parser.add_argument("--output", type=Path, required=True, metavar="DB", help="SQLite output file")
    options = parser.parse_args(args)

    try:
        count = migrate_jsonl_to_sqlite(options.input, options.output)
        print(f"Exported {count} events to {options.output}")
        return 0
    except OSError:
        print("DayTrace export I/O error.", file=sys.stderr)
        return 1
    except Exception:
        print("DayTrace could not export events.", file=sys.stderr)
        return 1


def _report(args: list[str]) -> int:
    parser = _ReplayParser(prog="daytrace report", allow_abbrev=False,
                           description="Generate daily activity report.")
    parser.add_argument("--input", type=Path, required=True, metavar="FILE", help="JSONL input file")
    parser.add_argument("--date", type=str, default=None, help="report date (default: today)")
    parser.add_argument("--llm", action="store_true", help="use local LLM to generate summary")
    parser.add_argument("--model", type=str, default="llama3.2", help="Ollama model name")
    options = parser.parse_args(args)

    context = generate_daily_report(options.input, options.date)
    
    if options.llm:
        import asyncio
        prompt = generate_llm_prompt(context)
        print("正在调用本地大模型生成报告...\n")
        summary = asyncio.run(call_ollama(prompt, options.model))
        print("=== 每日活动报告 ===\n")
        print(summary)
        print("\n=== 原始数据 ===\n")
        print(context)
    else:
        print("=== 每日活动报告 ===\n")
        print(context)
    
    return 0


def main() -> int:
    if sys.argv[1:2] == ["replay"]:
        return _replay(sys.argv[2:])
    if sys.argv[1:2] == ["timeline"]:
        return _timeline(sys.argv[2:])
    if sys.argv[1:2] == ["export"]:
        return _export(sys.argv[2:])
    if sys.argv[1:2] == ["report"]:
        return _report(sys.argv[2:])
    from daytrace.service import main as collect

    return collect()
