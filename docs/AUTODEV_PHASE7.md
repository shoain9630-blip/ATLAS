# ATLAS CORE — Phase 7 AutoDev & Software Engineering

## Implemented foundation

- QUEEN prompt construction for code generation, debugging, architecture analysis and deep review through the existing central chat and model-routing pipeline.
- Deterministic local source checks for credential literals, unstructured coroutine scopes, broad exception catches, external process launches, TODO/FIXME markers, Kotlin non-null assertions and risky WebView file access.
- Workspace starter files for a website, a small canvas game, Kotlin and Android feature modules.
- GitHub branch-and-pull-request helper: creates an isolated branch, commits one selected file and opens a PR using the user's GuardianVault token. The token is never logged or persisted by this helper.
- GitHub Actions CI runs Android unit tests and assembles a debug APK on pushes, pull requests and manual dispatch. Successful APKs are retained as short-lived artifacts.

## Limits and safety

Static review is heuristic, not a compiler or full security scanner. Android starter files are feature seeds, not complete standalone Gradle projects. Generated source is never executed automatically. CI results, not model assertions, determine whether a build or test passed. Review every pull-request diff and CI check before merging.

## Remaining production work

A multi-file IDE with language-server diagnostics, patch application and conflict resolution; in-app workflow-run status and log viewing; remote build-error-to-patch loops; project-specific test generation; verified dependency and architecture graphs; and complete app/game/web scaffolding remain future work.
