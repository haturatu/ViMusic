package app.vimusic.android.utils

import android.content.Context
import android.os.Environment
import java.io.File

internal fun Context.findRemovableCacheDir(): File? =
    externalCacheDirs.filterNotNull().firstOrNull { directory ->
        try {
            Environment.getExternalStorageState(directory) == Environment.MEDIA_MOUNTED &&
                Environment.isExternalStorageRemovable(directory) &&
                directory.isDirectory &&
                directory.canWrite()
        } catch (_: IllegalArgumentException) {
            // The volume may disappear between enumerating and checking the cache directories.
            false
        }
    }
