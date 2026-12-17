# Decisions

Where the spec is ambiguous, Lunora takes the [L] default from 12-open-questions.md or makes its own call, recorded here.

| # | Topic | Decision |
|---|---|---|
| D1 | SDK levels | minSdk 29, compile/target SDK 36. |
| D2 | Package id | `io.github.kebasaa.lunora` (the repository owner's GitHub namespace); debug builds add `.debug`. |
| D3 | Gradle wrapper | Wrapper jar from the official Gradle distribution; a minimal POSIX `gradlew` launcher. CI validates the jar checksum. |
| D4 | Backup | Auto-backup of the database and settings only, never audio (01 §8). |
