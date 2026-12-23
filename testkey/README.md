# Test-build signing key

`serena-test-debug.keystore` signs the CI **test builds** (debug APKs) when the real release key
is not available. It is public on purpose: with one fixed key, each new test build installs over
the previous one without uninstalling.

- Store and key password: `android`, alias: `serena_test` (the usual Android debug convention).
- Never use it for a real release. Real releases use the separate release key from GitHub secrets.
- Because anyone can sign with this key, only install test builds from the official
  GitHub release page (`releases/tag/test-build`).
