package radio.ui

import androidx.compose.runtime.Composable
import org.jetbrains.compose.web.ExperimentalComposeWebApi
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.TagElement
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.HTMLElement
import org.w3c.dom.Node
import org.w3c.dom.events.FocusEvent

/** A native disclosure that also closes when the user picks an item or moves away. */
@OptIn(ExperimentalComposeWebApi::class)
@Composable
fun Menu(label: String, description: String, content: @Composable () -> Unit) {
    TagElement<HTMLElement>("details", {
        classes("menu")
        ref { menu ->
            menu.addEventListener("focusout", { event ->
                val next = (event as FocusEvent).relatedTarget as? Node
                if (next != null && !menu.contains(next)) menu.removeAttribute("open")
            })
            menu.addEventListener("click", { event ->
                val target = event.target as? HTMLElement
                if (target?.closest(".items a, .items button") != null) menu.removeAttribute("open")
            })
            onDispose { }
        }
    }) {
        TagElement<HTMLElement>("summary", { attr("aria-label", description) }) { Text(label) }
        Div({ classes("items") }) { content() }
    }
}
