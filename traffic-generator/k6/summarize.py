"""k6 요약 JSON(summary.json)에서 요약표 한 줄과 API별 p95 한 줄을 만든다.

사용: python3 summarize.py <실행 폴더> <시나리오> <BASE_RPS> [메모] [--append <요약표 파일>]
--append를 주면 요약표 파일의 "실행 기록"·"API별 p95" 표 끝에 각각 한 줄을 덧붙인다.
"""

import json
import os
import sys

# 요구사항의 API별 p95 목표 (ms)
TARGETS = [
    ("GET /webtoons", 30),
    ("GET /webtoons/{id}", 50),
    ("GET /episodes/{no}", 50),
    ("POST /subscriptions", 50),
    ("POST /purchases", 200),
]


def metric(summary, name):
    return summary.get("metrics", {}).get(name, {})


def p95(summary, api_name):
    m = metric(summary, f"http_req_duration{{name:{api_name}}}")
    return m.get("p(95)")


def main():
    args = sys.argv[1:]
    append_to = None
    if "--append" in args:
        i = args.index("--append")
        append_to = args[i + 1]
        args = args[:i] + args[i + 2 :]
    run_dir, scenario, base_rps = args[0], args[1], args[2]
    note = args[3] if len(args) > 3 else ""

    summary = json.load(open(os.path.join(run_dir, "summary.json")))
    reqs = metric(summary, "http_reqs")
    dur = metric(summary, "http_req_duration")
    failed = metric(summary, "http_req_failed")
    dropped = metric(summary, "dropped_iterations").get("count", 0)
    top = metric(summary, "top_new_requests").get("count", 0)
    reads = metric(summary, "read_requests").get("count", 0)
    top_share = f"{top / reads:.0%}" if reads else "-"
    stamp = os.path.basename(run_dir.rstrip("/"))

    run_row = (
        f"| {stamp} | | {scenario} | 1 | | {reqs.get('rate', 0):.0f} | {dur.get('p(95)', 0):.0f} |"
        f" {failed.get('value', 0):.2%} | {dropped} | `{stamp}/` | BASE_RPS={base_rps}, 상위 20 새 회차 비중 {top_share}"
        f"{', ' + note if note else ''} |"
    )
    api_row = f"| {stamp} | | " + " | ".join(
        (f"{v:.0f}" if (v := p95(summary, n)) is not None else "-") + f" / {goal}" for n, goal in TARGETS
    ) + " |"

    if append_to:
        text = open(append_to).read()
        head, _, rest = text.partition("## API별 p95")
        head = head.rstrip("\n") + "\n" + run_row + "\n\n"
        rest = "## API별 p95" + rest.rstrip("\n") + "\n" + api_row + "\n"
        open(append_to, "w").write(head + rest)
    else:
        print(run_row)
        print(api_row)


if __name__ == "__main__":
    main()
