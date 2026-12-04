package ru.rockxi.fff.ui.harness

import android.net.Uri
import android.widget.TextView
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.MarkwonConfiguration
import io.noties.markwon.LinkResolverDef

@Composable
internal fun FinishedSteps(steps: List<String>) {
    if (steps.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }) { Text("Ход работы · ${steps.size}") }
    if (expanded) steps.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
}

@Composable
internal fun HarnessMarkdown(content: String) {
    val context = LocalContext.current
    val renderer = remember(context) {
        Markwon.builder(context).usePlugin(object : AbstractMarkwonPlugin() {
            override fun configureConfiguration(builder: MarkwonConfiguration.Builder) {
                builder.linkResolver { view, link ->
                    if (Uri.parse(link).scheme?.lowercase() in setOf("https", "http")) {
                        LinkResolverDef().resolve(view, link)
                    }
                }
            }
        }).build()
    }
    val color = MaterialTheme.colorScheme.onSurface.toArgb()
    val accent = MaterialTheme.colorScheme.primary.toArgb()
    val rendered = remember(renderer,content) { renderer.toMarkdown(content) }
    AndroidView(factory = { TextView(it).apply { textSize=16f; setTextIsSelectable(true) } },
        update = { view ->
            view.setTextColor(color)
            view.setLinkTextColor(accent)
            if (view.tag !== rendered) {
                renderer.setParsedMarkdown(view, rendered)
                view.tag = rendered
            }
        })
}
