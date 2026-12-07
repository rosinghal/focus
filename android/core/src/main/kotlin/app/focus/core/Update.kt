package app.focus.core

const val UPDATE_CHECK_MS = 6 * 60 * 60_000L
const val UPDATE_RETRY_MS = 10 * 60_000L

data class Release(val tag: String, val apkUrl: String?)

fun versionCode(tag: String): Int? {
    val parts = tag.removePrefix("v").split('.').map { it.toIntOrNull() ?: return null }
    if (parts.size != 3) return null
    return parts[0] * 10_000 + parts[1] * 100 + parts[2]
}

fun newestUpdate(currentCode: Int, releases: List<Release>): Release? =
    releases
        .filter { it.apkUrl != null }
        .mapNotNull { release -> versionCode(release.tag)?.let { it to release } }
        .filter { (code, _) -> code > currentCode }
        .maxByOrNull { (code, _) -> code }
        ?.second
