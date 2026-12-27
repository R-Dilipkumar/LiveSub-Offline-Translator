package com.example.asr

/** What the installer needs to know of a model on the Models tab, for speech or for translation. */
interface DownloadableModel {
    val id: String
    val name: String
    val downloadUrl: String
    /** Exact size of the archive on the server (what the download shows). */
    val totalSizeBytes: Long
    // Of the archive that was tested. The server's file may be replaced later: a different one is
    // installed only if it passes its trial, like every new model.
    val archiveSha256: String
    val memoryMb: Int
    /** The files of the archive that are kept; everything else in it is skipped. */
    val fileNames: Set<String>
}
