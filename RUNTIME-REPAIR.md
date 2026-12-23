# SealEx runtime and foreground-service repair

Branch: `release/sealex-runtime`. Starting revision: `40057c545f52e460c08778ac6b4a24d9174648ab` (signed build #2).

## Device evidence (2026-12-23)

On Android 14, sharing an authorized link from CardLAB to QuickDownloadActivity starts the foreground service while visible. A subsequent binding from the background is rejected by Android: `ForegroundServiceStartNotAllowedException` in `DownloadService.onBind`; the main thread fails and the background crash-report activity is blocked. Reopening after process termination restores incomplete jobs as cancelled. User observed that opening Seal before metadata retrieval completed could avoid the failure.

## Repair

- Start the queue's service lease at enqueue/retry, from the user-facing action.
- Retain it through Idle, FetchingInfo, ReadyWithInfo, and Running, independent of legacy command service ownership.
- Schedule work only after the foreground service confirms its binding. A rejected binding produces retryable errors for pending tasks rather than crashing or starting unprotected work.
- Release when the queue contains only terminal tasks. Keep package, signing identity, folder conventions, runtime and CardLAB sharing unchanged.
- Run queue-state regression tests during the next fresh signed ARM64 build.

## Acceptance

Install in place using the existing AudioEngine signing key. Share authorized test media from CardLAB, remain in CardLAB until metadata and download finish, then open Seal. Repeat with two queued files, retry a failed/cancelled task, cancel a queued task and confirm the service notification clears after all tasks settle. Confirm CardLAB detects the completed audio. If failure recurs, capture Android logcat; do not weaken platform restrictions. Wi-Fi authentication reliability is separate.

Compilation and device acceptance pending for this change. No authentication or network changes.
