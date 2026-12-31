# ATLAS CORE — GitHub Developer Integration

## Connection
ATLAS stores its GitHub credential in GuardianVault (Android Keystore-backed when supported). Use a fine-grained GitHub token scoped only to the repositories you need. Suggested repository permissions: Contents (read/write), Metadata (read), Pull requests (read/write), Issues (read/write), and Actions (read). Never commit a token, client secret, or local `.env` file.

## Developer Workspace
The GitHub screen provides live repository browsing, branch listing, file reads, file editing, Git commits and pushes, pull-request listing, issue listing, and GitHub Actions run inspection. File edits are committed through Git's blob/tree/commit API and update the selected branch without force-pushing.

## CI
`.github/workflows/android-ci.yml` runs Android unit tests and assembles a debug APK for pushes and pull requests. Reports and the APK are uploaded as workflow artifacts. Open the Actions tab to inspect the latest result.

## Important boundaries
- Repository mutations use the currently selected owner/repository/branch. Review these fields before committing.
- The app does not store GitHub OAuth client secrets in the APK. OAuth App secrets must never be embedded in a mobile client; use a backend broker for confidential OAuth flows.
- A successful API response is not a successful build. Treat CI as passed only when GitHub reports a completed run with conclusion `success`.
