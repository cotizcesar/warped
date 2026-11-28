package com.warped.data.local.imagegen

import java.io.File

/** Image-generation bundles offered by Warped (mirrored in warped-community). */
object ImageBundles {
    /** Photo templates' encoder (bundled in assets/imagegen; full text in TAESD_LICENSE.txt). */
    const val PHOTO_ENCODER_CREDIT = "Photo encoder: TAESD © 2023 Ollin Boer Bohan, MIT License"

    data class Bundle(
        val id: String,
        val displayName: String,
        val repo: String,
        val totalBytes: Long,
        val license: String,
        val licenseUrl: String,
        val attribution: String,
        val resolution: Int,
        val steps: Int,
    )

    val SD_TURBO = Bundle(
        id = "sd-turbo-int8",
        displayName = "SD-Turbo (INT8)",
        repo = "warped-community/SD-Turbo-Mobile-INT8-litert",
        totalBytes = 1_319_648_533L,
        license = "Stability AI Community License",
        licenseUrl = "https://huggingface.co/stabilityai/sd-turbo/blob/main/LICENSE.md",
        attribution = "Powered by Stability AI",
        resolution = 512,
        steps = 1,
    )

    /** Rejects absolute paths and `..` segments from manifests. */
    fun safePath(relative: String): String {
        require(!relative.startsWith("/") && relative.split('/').none { it == ".." || it.isEmpty() }) {
            "Unsafe bundle path: $relative"
        }
        return relative
    }

    /** Installed = manifest present and every listed file has its exact size. */
    fun isComplete(dir: File): Boolean {
        val manifestFile = File(dir, "manifest.json")
        if (!manifestFile.exists()) return false
        val manifest = runCatching { ImageBundleManifest.parse(manifestFile.readText()) }.getOrNull() ?: return false
        if (manifest.files.isEmpty()) return false
        return manifest.files.all { (name, spec) ->
            val f = File(dir, runCatching { safePath(name) }.getOrNull() ?: return false)
            f.isFile && f.length() == spec.bytes
        }
    }

    fun resolveUrl(bundle: Bundle, path: String) = "https://huggingface.co/${bundle.repo}/resolve/main/${safePath(path)}"
}
