# CardLAB Audio Engine security baseline

Upstream SealEx 107ce08df7f9033eb5aa92e615bec066812ed24a; retain GPL license and attribution. This branch is intentionally non-operational as an external acquisition service. Legacy AIDL disabled and non-exported, no launcher/share filters, no broad storage/install/battery exemption permissions, no backup, no cleartext, scoped provider, no startup cookie restoration. Internal work directory. New package identity; Android 11+. No upstream signing key may be used. Inherited UI, updater and downloader code remain and require further audit; manifest and runtime behavior not yet verified. Do not distribute this checkpoint. CI debug only, no release signing.

## Status handshake
New signature-protected status-only Binder endpoint, with exact CardLAB package/UID and same-signature checks on every method. Reports protocol 1 and audio import unavailable. Debug package permission is distinct. No download or file API is exposed. CardLAB client wiring and physical negative tests pending. CI not observed for prior commit; fork Actions may require activation.

## CI activation checkpoint
Repository owner reports fork workflows enabled. Fresh push requests debug compilation and unit tests; no release signing or publication. Runtime audit remains open: isolate status startup from native engine initialization, remove sensitive crash reporting, and constrain inherited directory and updater behavior before enabling acquisition.
