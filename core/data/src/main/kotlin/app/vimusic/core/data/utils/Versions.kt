package app.vimusic.core.data.utils

inline val String.version get() = Version(
    removePrefix("v")
        .split(".")
        .mapNotNull { it.toIntOrNull() }
)

// Gradle appends transport-flavor and build-type suffixes to the numeric versionName.
// Keep release-tag parsing separate from normalization of installed builds.
val String.installedVersion get() = substringBefore("-").version

@JvmInline
value class Version(private val parts: List<Int>) {
    val major get() = parts.firstOrNull()
    val minor get() = parts.getOrNull(1)
    val patch get() = parts.getOrNull(2)

    companion object {
        private val comparator = compareBy<Version> { it.major } then
                compareBy { it.minor } then
                compareBy { it.patch }
    }

    operator fun compareTo(other: Version) = comparator.compare(this, other)
}
