# Contributing

Work on a short-lived branch with a clear purpose. Follow AGENTS.md and the
repository README for source layout, dependency compatibility and checks.

Open a pull request targeting `main`. Explain the problem, the resulting
behavior and the checks run. Changes to `main` must go through pull requests;
do not push directly or merge locally into `main`.

After the pull request merges, delete its source branch. GitHub's automatic
head-branch deletion is enabled for this repository. Run `git fetch --prune`
locally to remove stale remote-tracking refs. Once any local work is saved,
update local `main` with `git pull --ff-only` and delete the merged local
branch with `git branch -d <branch>`. If Git refuses, inspect the branch before
removing anything; unmerged work must be preserved.

Keep worlds, credentials, generated builds, caches and installation packages
out of Git. Publishing artifacts or deploying an installed world is a
separate action from merging source changes.

Before opening a PR, run `python scripts/verify_source_tracking.py`. This
checks the migrated source inventory against Git and rejects ignore rules
that hide client or server source packages. It complements the build: a local
build can accidentally consume ignored source files absent from a fresh clone.
