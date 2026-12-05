"""DayTrace console entry point and offline text report."""

import argparse
import sys
from collections import Counter
from pathlib import Path

from daytrace.processor import replay_file
from daytrace.sessions import SessionResult, build_sessions
from daytrace.state import Activity
from daytrace.statistics import ActivitySummary, summarize_sessions


def _percent(share: float | None) -> str:
    return "n/a" if share is None else f"{share:.2%}"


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


def main() -> int:
    if sys.argv[1:2] == ["replay"]:
        return _replay(sys.argv[2:])
    from daytrace.service import main as collect

    return collect()
