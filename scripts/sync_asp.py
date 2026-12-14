"""Run from the repository root. Never check out or execute incoming code."""
import subprocess
import sys

REPO = "AsteriMC/AdvancedSlimePaper"
UPSTREAM = "https://github.com/InfernalSuite/AdvancedSlimePaper.git"
# Official branch, fast-forward-only mirror, review target (if customized).
BRANCHES = [
    ("main", "upstream/main", "main"),
    ("develop", "develop", None),
    ("dev/26.2", "upstream/dev/26.2", "dev/26.2"),
    ("dev/26.3", "upstream/dev/26.3", "dev/26.3"),
    ("dev/26.4", "dev/26.4", "asteri/26.4"),
]


def run(*args):
    return subprocess.check_output(args, text=True).strip()


def ancestor(old, new):
    result = subprocess.run(["git", "merge-base", "--is-ancestor", old, new])
    if result.returncode not in (0, 1):
        result.check_returncode()
    return result.returncode == 0


def sync(source, mirror, target):
    # Resolve the exact upstream tip. A deleted upstream ref must never reuse a stale one.
    run("git", "fetch", "--no-tags", UPSTREAM, "refs/heads/" + source)
    tip = run("git", "rev-parse", "FETCH_HEAD^{commit}")
    ref = "refs/heads/" + mirror
    remote = run("git", "ls-remote", "--heads", "origin", ref)
    current = None
    if remote:
        current = remote.split()[0]
        if current != tip and not ancestor(current, tip):
            raise RuntimeError(f"{mirror} diverged. Inspect both histories manually.")
    if current != tip:
        run("git", "push", "origin", f"{tip}:{ref}")
    print(f"{mirror} = {tip}", flush=True)
    if not target or ancestor(tip, "refs/remotes/origin/" + target):
        return

    # Reuse the open PR. Advancing its head updates the diff automatically.
    url = run("gh", "pr", "list", "-R", REPO, "--state", "open", "--base", target,
              "--head", mirror, "--json", "url", "--jq", ".[0].url // empty")
    if not url:
        print(f"https://github.com/AsteriMC/AdvancedSlimePaper/compare/{target}...{mirror}", flush=True)
        url = run("gh", "pr", "create", "-R", REPO, "--base", target, "--head", mirror,
                  "--title", f"Merge InfernalSuite {source} into {target}",
                  "--body", "Review version and patch compatibility. Use a merge commit. "
                  "Keep the mirror branch unchanged. See UPSTREAM.md on main for conflicts.")
    print(url, flush=True)


if __name__ == "__main__":
    failed = False
    for row in BRANCHES:
        try:
            sync(*row)
        except (subprocess.CalledProcessError, RuntimeError) as error:
            print(f"::error::{row[0]}: {error}", file=sys.stderr)
            failed = True
    sys.exit(int(failed))
