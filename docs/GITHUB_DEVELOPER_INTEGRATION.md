# ATLAS CORE — GitHub Developer Integration

## Connection
ATLAS stores its GitHub credential in GuardianVault (Android Keystore-backed when supported). Use a fine-grained GitHub token scoped only to the repositories you need. Suggested repository permissions: Contents (read/write), Metadata (read), Pull requests (read/write), Issues (read/write), and Actions (read). Never commit a token, client secret, or local `.env` file.

For OAuth Device Flow, create a GitHub OAuth App, enable Device Flow, and configure its public Client ID in the Android GitHub screen. Do not embed an OAuth client secret in the APK. The device flow is not considered verified until a user completes authorization on a real device and the token is successfully stored and read back from GuardianVault.

## Developer Workspace
The GitHub screen provides repository browsing, file reads/edits, branch creation/switching, commit and push, pull-request and issue operations, workflow discovery/dispatch, CI check-run inspection, artifact listing, branch comparison, and overlapping-change diagnostics. File edits are committed through Git's blob/tree/commit API and update the selected branch without force-pushing.

The conflict diagnostic compares changed file paths from two branches against a common base. Overlapping paths are conflict candidates only; GitHub's actual merge result remains authoritative.

## CI
`.github/workflows/android-ci.yml` runs Android unit tests and assembles a debug APK for pushes and pull requests. Test reports and the APK are uploaded as workflow artifacts. Treat CI as passed only when GitHub reports a completed run with conclusion `success` and the expected artifacts are present.

## Important boundaries
- Repository mutations use the currently selected owner/repository/branch. Review these fields before committing.
- GitHub tokens are never written to logs. Device authorization codes are short-lived and must be restarted after expiry.
- The app does not store GitHub OAuth client secrets in the APK. OAuth App secrets must never be embedded in a mobile client; use a backend broker for confidential OAuth flows.
- Cloud API tests do not replace testing the actual Android app on a physical device.
