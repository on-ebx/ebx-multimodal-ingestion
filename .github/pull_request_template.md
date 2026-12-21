## What and why

<!-- One or two sentences: what changes for a user, steward or administrator, and why. -->

## Checks

- [ ] `./build.sh` passes (offline checks: write the count)
- [ ] Tested on an ON EBX 6.3 instance; say which pages or services
- [ ] Synthetic documents only; no customer file, key or password in the change
- [ ] Public ON EBX API only; no reflection, no internal class
- [ ] No new library, or: reason, SHA-256 pin, `THIRD-PARTY-NOTICES.md` entry and a clean `DepsCheck`
- [ ] Reading without AI touched? `LocalCheck` score before and after:
- [ ] README, user guide and CHANGELOG updated where users see a change
