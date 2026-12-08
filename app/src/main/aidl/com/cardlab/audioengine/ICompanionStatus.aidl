package com.cardlab.audioengine;

import android.os.ParcelFileDescriptor;

interface ICompanionStatus {
    int protocolVersion();
    boolean supportsAudioImport();
    // Protocol 2. Explicit approval is required in CardLAB before calling.
    String startAuthorizedAudio(String source, String url);
    long[] audioStatus(String jobId);
    @nullable ParcelFileDescriptor takeAudio(String jobId);
    void cancelAudio(String jobId);
    // Optional appended diagnostic transaction; no URLs, messages or response bodies.
    int audioFailureCode(String jobId);
    boolean supportsDirectAudio();
}
