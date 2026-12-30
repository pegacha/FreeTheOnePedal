package io.github.pegacha.freetheonepedal.ui

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

private val link = Regex("""\[([^]]+)]\(([^)]+)\)""")

/** NOTICE.md and the licences, without their Markdown. */
internal fun creditsText(text: String): List<String> = text
    .replace(link) { (if (it.groupValues[2].startsWith("http")) "${it.groupValues[1]} (${it.groupValues[2]})" else it.groupValues[1]) }
    .replace("**", "").replace("`", "")
    // Lines are only broken on purpose in the licences.
    .let { val licences = it.indexOf("\nMIT License\n").coerceAtLeast(0); it.take(licences).replace(Regex("(?<=\\S)\n *(?=[^-\\s#])"), " ") + it.drop(licences) }
    .split(Regex("\n\\s*\n"))
    .map { it.replace(Regex("(?m)^#+ "), "").trim('\n') }

@Composable
fun CreditsDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val paragraphs = remember { creditsText(context.assets.open("credits.txt").use { it.readBytes().decodeToString() }) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Credits") },
        text = { LazyColumn { items(paragraphs) { Text(it + "\n", style = MaterialTheme.typography.bodySmall) } } },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}
