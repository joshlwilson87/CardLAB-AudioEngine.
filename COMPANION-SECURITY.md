# CardLAB Audio Engine security baseline

Upstream SealEx 107ce08df7f9033eb5aa92e615bec066812ed24a; retain GPL license and attribution. This branch is intentionally non-operational as an external acquisition service. Legacy AIDL disabled and non-exported, no launcher/share filters, no broad storage/install/battery exemption permissions, no backup, no cleartext, scoped provider, no startup cookie restoration. Internal work directory. New package identity; Android 11+. No upstream signing key may be used. Inherited UI, updater and downloader code remain and require further audit; manifest and runtime behavior not yet verified. Do not distribute this checkpoint. CI debug only, no release signing.

## Status handshake
New signature-protected status-only Binder endpoint, with exact CardLAB package/UID and same-signature checks on every method. Reports protocol 1 and audio import unavailable. Debug package permission is distinct. No download or file API is exposed. CardLAB client wiring and physical negative tests pending. CI not observed for prior commit; fork Actions may require activation.

## CI activation checkpoint
Repository owner reports fork workflows enabled. Fresh push requests debug compilation and unit tests; no release signing or publication. Runtime audit remains open: isolate status startup from native engine initialization, remove sensitive crash reporting, and constrain inherited directory and updater behavior before enabling acquisition.

## Isolated status runtime
The status checkpoint uses the framework Application, not the inherited SealEx App. This prevents status binding from initializing MMKV, Koin, clipboard access, legacy directory preferences, notifications or downloader startup through App.onCreate. No network or foreground-service permissions are requested for the status-only variant; explicitly remove those inherited permissions during manifest merge. The legacy FileProvider is disabled until a scoped transfer design is tested. Inherited source remains for GPL compliance and future audit; do not enable it simply to make imports work. Merged manifest and physical startup must still be checked. The branch removes unrelated upstream automation, including the unpinned manual signing workflow; the default branch is untouched. Production signing remains a separate task using the existing CardLAB identity.

CI now checks the packaged debug manifest for the framework Application, disabled backup/cleartext, signature permission, forbidden network/storage/foreground/install permissions, no launcher and no enabled exported component other than the authenticated status service. AndroidX startup and profile installer entry points are removed. Any unexpected dependency manifest contribution must be investigated rather than silently allowlisted. These checks are not a substitute for device Binder tests.

CI #7 compiled and passed unit tests but correctly rejected the dependency-provided exported Compose PreviewActivity in the packaged manifest. Explicitly remove it, including in debug builds. Do not weaken the exported-component gate.
