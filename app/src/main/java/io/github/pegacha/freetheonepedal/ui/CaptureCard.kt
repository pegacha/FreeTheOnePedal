package io.github.pegacha.freetheonepedal.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.pegacha.freetheonepedal.R
import io.github.pegacha.freetheonepedal.captures.Kind
import io.github.pegacha.freetheonepedal.captures.ToneInfo
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A tone as TONE3000 shows it: its picture, what it is, who made it and how popular it is. */
@Composable
fun CaptureCard(
    title: String,
    kind: Kind,
    tone: ToneInfo?,
    files: Int,
    image: Picture?,
    avatar: Picture?,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    more: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodyMedium
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .combinedClickable(onLongClickLabel = if (onLongClick == null) null else "Rename", onLongClick = onLongClick, onClick = onClick)
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    Modifier.size(104.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(if (kind == Kind.NAM) R.drawable.ic_level else R.drawable.ic_tab_pedal), null, Modifier.size(36.dp), tint = quiet)
                    PictureView(image, Modifier.fillMaxSize())
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        tone?.gear?.let { Text(it, style = small, color = quiet) }
                        Text(
                            kind.badge,
                            Modifier.clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(horizontal = 6.dp, vertical = 1.dp),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (tone != null) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (avatar != null) PictureView(avatar, Modifier.size(22.dp).clip(CircleShape))
                            Text(tone.creator, Modifier.weight(1f, fill = false), style = small, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            tone.published?.let { Text(age(System.currentTimeMillis() - it), style = small, color = quiet) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        tone?.downloads?.let { Count(R.drawable.ic_download, short(it)) }
                        Count(R.drawable.ic_folder, "$files")
                    }
                }
            }
            more?.invoke(this)
        }
    }
}

@Composable
private fun Count(@DrawableRes icon: Int, text: String) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(painterResource(icon), null, Modifier.size(18.dp), tint = quiet)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = quiet)
    }
}

/** 29000 as "29K". */
internal fun short(count: Int): String = when {
    count < 1000 -> "$count"
    count < 1_000_000 -> "${count / 1000}K"
    else -> "${count / 1_000_000}M"
}

internal fun age(millis: Long): String {
    val days = millis / 86_400_000
    return when {
        days < 1 -> "today"
        days < 7 -> "${days}d"
        days < 30 -> "${days / 7}w"
        days < 365 -> "${days / 30}mo"
        else -> "${days / 365}y"
    }
}

/** A picture to be shown once [read] has it. */
class Picture(val key: String, val read: suspend () -> ByteArray?)

fun File.asPicture() = Picture("$path ${lastModified()}") { withContext(Dispatchers.IO) { readBytes() } }

private val pictures = object : LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
}

@Composable
fun PictureView(picture: Picture?, modifier: Modifier, description: String? = null) {
    if (picture == null) return
    // Another picture starts anew: otherwise the one before would stay.
    key(picture.key) {
        val shown by produceState(pictures[picture.key]) {
            if (value == null) value = picture.read()?.let { withContext(Dispatchers.Default) { decode(it) } }?.also { pictures.put(picture.key, it) }
        }
        shown?.let { Image(it, description, modifier, contentScale = ContentScale.Crop) }
    }
}

/** No larger than a card needs. */
private fun decode(content: ByteArray): ImageBitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(content, 0, content.size, options)
    var sample = 1
    while (minOf(options.outWidth, options.outHeight) / (sample * 2) >= 320) sample *= 2
    return BitmapFactory.decodeByteArray(content, 0, content.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}
