## Kotlin style

Run `./ktlint` from the repository root to check Kotlin style locally and
`./ktlint -F` to apply automatic fixes. Review the diff and rerun the check
for any issues that need manual edits. CI runs the same check.

The wrapper uses Bash, Java 17+, curl and shasum. It downloads ktlint from
Maven Central on first use and verifies its SHA-256 checksum before each run.
