# Asteri upstream maintenance

The scheduled workflow on main checks InfernalSuite every six hours. For a manual
check, run **Sync AdvancedSlimePaper** from Actions on main.

| Official | Asteri mirror (fast-forward only) | Asteri development / PR base |
| --- | --- | --- |
| main | upstream/main | main |
| develop | develop | — |
| dev/26.2 | upstream/dev/26.2 | dev/26.2 |
| dev/26.3 | upstream/dev/26.3 | dev/26.3 |
| dev/26.4 | dev/26.4 | asteri/26.4 |

Commit custom work to the last column only. A change on one version does not
automatically port to another. For a new release, create its custom branch
from the official tip, port applicable fixes and add a row in scripts/sync_asp.py.
The arena agent targets ASP 26.2 b09dd36. Check bytecode and rebuild for the
target runtime before enabling it on another release.

The workflow never force-pushes, merges into custom branches, or deploys.
Review the diff, apply Paper patches, build and run relevant tests before
merging. Use **Create a merge commit** to preserve upstream ancestry.
Keep mirror branches. If a mirror diverges or upstream deletes a branch,
inspect the histories and adjust the mapping before resuming that row.

## Conflicts

Avoid resolving conflicts on the mirror. In a clean checkout create a temporary
branch from the custom target, merge the mirror there and resolve locally.
For example, for 26.4 run

```sh
git fetch origin
git switch -c integrate/26.4 origin/asteri/26.4
git merge --no-ff origin/dev/26.4
```

After resolving, testing and committing, push the integration branch and
merge its PR into asteri/26.4 with a merge commit. Close the superseded PR
if still open.

GitHub Actions needs write access to contents and pull requests, and permission
to create pull requests. If PR creation is blocked, use the comparison URL in
the failed run. The mirrors still advance independently of PR creation.
