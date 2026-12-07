# AndroidWorld Phone build and receipts

`androidworld-phone-debug.apk` is the separate `edu.cs211.androidworld` research app. It does not replace Project B. Install and configuration instructions are in [ANDROIDWORLD_PHONE.md](../../ANDROIDWORLD_PHONE.md).

APK SHA-256: `821b05d98301c50e1551023934c220043dbac3f26cdb03a0a6b2c1da30b51772`.

`validation/checks.json` records host, device and existing-project checks. `validation/live-tasks.json` records selected real Gemini task runs and evaluator outcomes. These are demonstrations on the documented device and seed, not an AndroidWorld success-rate measurement. Development runs also encountered model timeouts/503s, initialization failures and a correctly rejected completion in a stale directory.

Receipts omit raw UI observations, storage paths and API credentials. Raw event journals remain on the phone and can be exported through the app for local inspection.
