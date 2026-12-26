#!/usr/bin/env python3
"""공개 저장소의 실제 버그로 측정 케이스를 만든다.

samples/real-bugs/cases.json 에는 저장소·커밋·버그 줄만 있다. 남의 코드는 이 저장소에 넣지 않고,
잴 때마다 GitHub 에서 받아 EvalService 가 읽는 모양(change.diff, expected.json, after/)으로 만든다.

  python3 samples/tools/fetch_real_bugs.py --split tune --kind bug --out build/real-bugs

--kind bug   : 버그가 처음 들어온 커밋. 그 줄을 짚어야 맞힘
--kind fixed : 그 버그를 고친 커밋. 짚을 게 없어야 정상이라, 지적이 나오면 잘못된 지적 후보
"""
import argparse
import io
import json
import shutil
import subprocess
import tarfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCES = [":(glob)**/*.java", ":(glob)**/*apper*/**/*.xml", ":(glob)**/*apper*.xml", ":(glob)**/*sqlmap*.xml"]


def git(repo_dir, *args, binary=False):
    out = subprocess.run(["git", "-C", str(repo_dir), *args], check=True, capture_output=True).stdout
    return out if binary else out.decode("utf-8", errors="replace")


def fetch(clones, repo, sha):
    """필요한 커밋과 그 부모만 받는다 (저장소 전체를 받지 않는다)."""
    repo_dir = clones / repo.replace("/", "__")
    if not repo_dir.exists():
        repo_dir.mkdir(parents=True)
        git(repo_dir, "init", "-q")
        git(repo_dir, "remote", "add", "origin", f"https://github.com/{repo}")
    git(repo_dir, "fetch", "-q", "--depth=2", "origin", sha)
    return repo_dir


def write_case(case, kind, clones, out, focus):
    sha = case["commit"] if kind == "bug" else case["fix"]
    repo_dir = fetch(clones, case["repo"], sha)
    target = out / case["id"]
    target.mkdir(parents=True)
    (target / "change.diff").write_bytes(git(repo_dir, "diff", "--no-renames", f"{sha}^", sha,
                                             *(["--", case["answer"][0]["path"]] if focus else []), binary=True))
    answer = case["answer"] if kind == "bug" else []
    (target / "expected.json").write_text(json.dumps({
        "title": case["bug"] if kind == "bug" else "고친 커밋: " + case["bug"],
        # 한 버그가 여러 파일에 걸쳐 있으면 그중 하나만 짚어도 되지만, 채점은 첫 파일로 한다
        "findings": [{"ruleId": "BUG", "path": a["path"], "match": a["lines"]} for a in answer[:1]],
    }, ensure_ascii=False, indent=2), encoding="utf-8")
    archive = subprocess.run(["git", "-C", str(repo_dir), "archive", sha, "--", *SOURCES], capture_output=True)
    if archive.returncode != 0:   # Mapper XML 이 없는 저장소
        archive = subprocess.run(["git", "-C", str(repo_dir), "archive", sha, "--", SOURCES[0]], capture_output=True, check=True)
    with tarfile.open(fileobj=io.BytesIO(archive.stdout)) as tar:
        tar.extractall(target / "after", filter="data")


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--split", choices=["tune", "holdout", "all"], default="tune")
    p.add_argument("--kind", choices=["bug", "fixed"], default="bug")
    p.add_argument("--only", default="", help="쉼표로 나눈 케이스 id")
    p.add_argument("--shard", default="1/1", help="나눠 돌릴 때 몇 번째/전체")
    p.add_argument("--focus", action="store_true", help="버그가 난 파일만 보여 준다 (고치는 동안 빨리 재려고. 최종 측정에는 쓰지 않는다)")
    p.add_argument("--out", type=Path, default=Path("build/real-bugs"))
    a = p.parse_args()
    cases = json.loads((ROOT / "real-bugs/cases.json").read_text(encoding="utf-8"))
    cases = [c for c in cases if a.split in ("all", c["split"])]
    if a.only:
        cases = [c for c in cases if c["id"] in a.only.split(",")]
    index, total = map(int, a.shard.split("/"))
    cases = cases[index - 1::total]
    target = a.out / f"{a.split}-{a.kind}"
    shutil.rmtree(target, ignore_errors=True)
    target.mkdir(parents=True)
    for c in cases:
        write_case(c, a.kind, a.out / "clones", target, a.focus)
        print(c["id"], c["repo"], flush=True)
    print(f"{len(cases)}개 → {target}")


if __name__ == "__main__":
    main()
