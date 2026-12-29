package app.simplifymy.browser.core.previews

import app.simplifymy.browser.core.database.PreviewMode

object PreviewOverwritePolicy {
    /**
     * Auto-capture (from page load, tab switch, or background hydrator) MUST NEVER
     * overwrite user-pinned viewport captures, custom cropped regions, or gallery photos.
     */
    fun canAutoOverwrite(existing: PreviewMode): Boolean = !existing.isCustomLocked

    /**
     * Stage 1 metadata fetcher (`og:image` / `twitter:image`) only fills tabs that have no preview yet.
     */
    fun canMetadataOverwrite(existing: PreviewMode): Boolean = existing == PreviewMode.NONE

    /**
     * Explicit user actions (Pin Current View, Crop Region, Pick Photo, Manual Refresh) always succeed.
     */
    fun canUserOverwrite(): Boolean = true
}
