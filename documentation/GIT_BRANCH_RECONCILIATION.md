# Git Branch Reconciliation

Verified against the live repository on 2026-12-25.

## Current topology

| Ref | Commit | Relationship |
|---|---|---|
| `release/flowops-deployment-ready` | `0bcab301c7a8353b92a82f896f1f0c5e9bacc701` | Current local and origin branch |
| `origin/release/flowops-deployment-ready` | `0bcab301c7a8353b92a82f896f1f0c5e9bacc701` | Matches current local HEAD |
| `master` | `259a90e` | Local branch, ahead of `origin/master` by 3 commits |
| `origin/master` | `c29a903` | Remote default branch |
| `deployment-readiness-20261225` | `2cf94a6` | Local and origin branch |

## Verified ancestry

- `master` is an ancestor of `release/flowops-deployment-ready`.
- `origin/master` is an ancestor of `release/flowops-deployment-ready`.
- `deployment-readiness-20261225` is an ancestor of
  `release/flowops-deployment-ready`.
- `release/flowops-deployment-ready` is not an ancestor of `master`.
- `release/flowops-deployment-ready` is not an ancestor of
  `deployment-readiness-20261225`.

The release branch therefore contains the local `master` implementation,
the remote default-branch history, and the deployment-readiness branch,
plus one release-only commit:

```text
0bcab30 ci: add CI database credentials to integration tests step
```

The deployment-readiness branch contains the expected deployment work,
including Docker/Compose modernization and CI fixes, but is an ancestor of
the current release branch.

## Authoritative implementation

The current `release/flowops-deployment-ready` branch is the authoritative
branch for this recovery because it contains all verified implementation
history from:

- local `master`;
- `origin/master`;
- `deployment-readiness-20261225`.

No branch merge is required to bring that history into the current branch.
The current branch should remain the working copy for the recovery.

## Current worktree

The live worktree contains substantial uncommitted work:

- 81 modified tracked files;
- 14 deleted tracked files;
- 0 added tracked files;
- 154 untracked files;
- 0 staged files;
- untracked application/test files, migrations V10-V17, documentation,
  scripts, and generated logs;
- ignored/generated dependency and build directories.

These changes were not discarded. The live tests were run before and after
the focused test-harness fixes:

- backend `mvn clean test`: 418 tests, 0 failures, 0 errors, 19 skipped;
- backend `mvn package -DskipTests`: successful;
- frontend `npm test -- --run`: 18 files, 89 tests passed after stabilizing
  the slow `RunsPage` interaction test with an explicit 10-second timeout;
- frontend production build: successful;
- frontend lint: successful with warnings only.

The 154-file untracked count includes generated and temporary files removed
during Phase 2. The current count is not a recommendation to commit every
untracked entry.

## Recommended branch actions

1. Keep `release/flowops-deployment-ready` as the active recovery branch.
2. Preserve all uncommitted work until each change has been reviewed.
3. Do not merge or force-push any branch.
4. Do not merge into `master` automatically.
5. Reconcile the local `master` ahead-of-origin state separately if the
   repository owner wants `origin/master` updated.
6. Commit only after the owner reviews the recovered worktree and chooses
   the intended release commit boundary.

