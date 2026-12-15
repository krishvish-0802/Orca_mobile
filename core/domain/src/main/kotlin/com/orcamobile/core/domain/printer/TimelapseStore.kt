package com.orcamobile.core.domain.printer

/** Keeps printers' time-lapse videos on the phone. */
interface TimelapseStore {
    /**
     * Downloads the video at [url] into the phone's Movies, as [title] (an .mp4 is added),
     * telling how far it is from 0 to 1 (null while the size isn't known). The saved video's
     * content address, to open or share.
     */
    suspend fun save(url: String, title: String, onProgress: (Float?) -> Unit): Result<String>
}
