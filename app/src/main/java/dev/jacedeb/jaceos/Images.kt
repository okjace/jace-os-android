package dev.jacedeb.jaceos

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** App icons from the web, kept in memory while the app runs. */
object Images {
    private val cache = ConcurrentHashMap<String, ImageBitmap>()

    fun decode(bytes: ByteArray?): ImageBitmap? = bytes?.let {
        runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull()
    }

    @Composable
    fun load(url: String?): ImageBitmap? {
        var image by remember(url) { mutableStateOf(url?.let { cache[it] }) }
        LaunchedEffect(url) {
            if (url == null || image != null) return@LaunchedEffect
            val loaded = withContext(Dispatchers.IO) { decode(Http.bytes(url)) }
            if (loaded != null) {
                cache[url] = loaded
                image = loaded
            }
        }
        return image
    }
}
