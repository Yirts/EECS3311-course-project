"""Evaluate one Kuma Case using one persistent Java Agent session, with Judge retries.

This is the course kit's evaluate.py with 2 changes:
- An optional saved Case file (run_<id>-case.json in /results) can be given. KUMA
  then loads that Case instead of generating a new one (create_run case_path), so
  no Case credit is used, and the Run gets a new Run ID.
- If the official Judge fails with ServiceBusyError or times out, the script waits
  and calls run.judge() again on the same Run. KUMA does not bill a failed Judge,
  and a retry after a retryable failure starts a fresh Judge attempt.

Usage (from /lesson):
    python evaluate_retry.py                       new Case, like evaluate.py
    python evaluate_retry.py run_<id>-case.json    reuse a saved Case
"""

import json
import os
import sys
import time
from pathlib import Path

from kuma import create_run, to_json
from kuma.errors import KumaTimeoutError, ServiceBusyError
from kuma.otlp import OtlpTraceReceiver

from evaluate import check_trace
from java_session import JavaSession

JUDGE_RETRIES = 3
RETRY_WAIT_SECONDS = 60
JUDGE_ERRORS = (ServiceBusyError, KumaTimeoutError)


def judge_with_retries(run):
    """Call run.judge() again after a failed Judge, up to JUDGE_RETRIES times."""
    for attempt in range(1, JUDGE_RETRIES + 1):
        if run.state == "report_ready":
            return
        print(
            f"Judge retry {attempt} of {JUDGE_RETRIES} on the same Run "
            f"in {RETRY_WAIT_SECONDS} s."
        )
        time.sleep(RETRY_WAIT_SECONDS)
        try:
            run.judge()
        except JUDGE_ERRORS as error:
            print("Judge failed:", error)


def main():
    """Generate or load one Case and judge it; keep the Java session alive across Inputs."""
    if len(sys.argv) > 2:
        raise SystemExit("Usage: python evaluate_retry.py [run_<id>-case.json]")
    case_file = sys.argv[1] if len(sys.argv) == 2 else None
    max_steps = int(os.environ.get("KUMA_MAX_STEPS", "3"))
    if not 1 <= max_steps <= 10:
        raise ValueError("KUMA_MAX_STEPS must be between 1 and 10")
    results = Path("/results")
    if case_file is None:
        source = {"agent_profile_path": "/workspace/requirement.md"}
    else:
        source = {"case_path": case_file}
    with OtlpTraceReceiver() as receiver:
        run = create_run(
            repo_path="/workspace",
            storage_path=results,
            max_steps=max_steps,
            track_files=True,
            upload_diff=False,
            save_local=True,
            trace_evidence=receiver.capture,
            **source,
        )
        try:
            if case_file is not None:
                print("Saved Case:", case_file, "New Run:", run.run_id)
            else:
                print("New Run:", run.run_id, "Case file:", run.run_id + "-case.json")
            run.save_case(run.run_id + "-case.json")
            group = run.executed_strategy_group
            if group:
                print(
                    "Group:",
                    group["strategy_group_id"],
                    group["strategy_group_version"],
                )
            with JavaSession() as agent:
                while (case_input := run.get_input(full=True)) is not None:
                    with receiver.step() as settings:
                        output = agent.ask(case_input.payload, settings)
                    try:
                        run.submit(output)
                    except JUDGE_ERRORS as error:
                        # Only the last Submission starts the Judge, so the Inputs are done.
                        print("Judge failed:", error)
                        break
            judge_with_retries(run)
            if run.state != "report_ready":
                raise SystemExit(
                    "No Judge report after the retries. Load the Case again later with: "
                    f"python evaluate_retry.py {run.run_id}-case.json"
                )
            report = to_json(run.report)
            path = results / (report["run_id"] + ".json")
            path.write_text(json.dumps(report, indent=2), encoding="utf-8")
            print("Report:", path.name)
            for item in run.history:
                check_trace(item)
            print("Run state:", run.state)
            print("Status:", report["status"])
            print("Issues:", len(report["issues"]))
            print("Evidence gaps:", len(report["evidence_gaps"]))
            print("Runtime warnings:", run.runtime_warnings)
        finally:
            if run.state in {"ready", "input_delivered"}:
                run.cancel()


if __name__ == "__main__":
    main()
