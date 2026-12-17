---
description: Workspace rules for language, commit conventions, and GitHub Actions CI builds
---

# Agent Guidelines

## Language & Code Style

- **English-Only Code & Comments**: All source code, identifiers, log messages, test names, and inline/doc comments MUST be written strictly in English. The only exception is localized user-facing UI string resources (e.g., `values-zh-rCN/strings.xml`).
- **English-Only Commit Messages**: All Git commit messages MUST be written in English and follow the Conventional Commits format:
  ```text
  <action>(<scope>): <summary>
  ```
  Examples:
  - `feat(tv): replace Video and Audio tabs with Home history screen`
  - `fix(medialibrary): guard against null playlist tracks on reload`
  - `ci(github): cache Gradle wrapper and dependencies`

## Build & Verification Workflow (Online CI Only)

- **Do Not Build Locally**: Do not clone `libvlcjni` or run local Gradle/NDK compilation tasks on the developer machine. All builds are executed online via GitHub Actions (`.github/workflows/build-32bit.yml`).
- **Auto-Commit, Push & Track CI**: After completing code updates:
  1. Verify `git status` and `git diff` to ensure all code, comments, and commit messages follow the English-only and `<action>(<scope>): <summary>` rules, and no temporary build directories exist.
  2. Stage, commit, and push the changes to GitHub to trigger the GitHub Actions build workflow.
  3. Monitor the triggered GitHub Actions workflow run (e.g., via `gh run list` and `gh run watch <run-id> --exit-status`) until it finishes completely.
  4. If the workflow fails, inspect the failed job logs (`gh run view <run-id> --log-failed`), fix all reported errors immediately, commit and push the fix, and continue tracking until the workflow succeeds.
