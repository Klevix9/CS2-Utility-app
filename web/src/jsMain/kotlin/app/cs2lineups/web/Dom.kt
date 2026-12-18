package app.cs2lineups.web

import app.cs2lineups.core.Click
import app.cs2lineups.core.GamePhase
import app.cs2lineups.core.GamePhases
import app.cs2lineups.core.Grenade
import app.cs2lineups.core.Movement
import app.cs2lineups.core.Side
import app.cs2lineups.core.Stance
import kotlinx.browser.document
import org.w3c.dom.Element
import org.w3c.dom.HTMLElement

/** Builds an element. Text always goes in as textContent, never HTML, since lineups can come from imported files. */
fun el(tag: String, cls: String? = null, text: String? = null, block: HTMLElement.() -> Unit = {}): HTMLElement {
    val e = document.createElement(tag) as HTMLElement
    if (cls != null) e.className = cls
    if (text != null) e.textContent = text
    e.block()
    return e
}

fun HTMLElement.add(tag: String, cls: String? = null, text: String? = null, block: HTMLElement.() -> Unit = {}): HTMLElement =
    el(tag, cls, text, block).also { appendChild(it) }

/** A text button, optionally with a leading SVG icon ([Icons] path). */
fun HTMLElement.button(text: String, cls: String = "btn", icon: String? = null, onClick: () -> Unit): HTMLElement =
    add("button", cls, text) {
        setAttribute("type", "button")
        if (icon != null) insertBefore(Icons.svg(icon, 18), firstChild)
        addEventListener("click", { onClick() })
    }

fun HTMLElement.clear() { while (firstChild != null) removeChild(firstChild!!) }

/** A row of single- or multi-select chips. */
fun <T> HTMLElement.chips(
    options: List<T>,
    isOn: (T) -> Boolean,
    label: (T) -> String,
    dot: ((T) -> String)? = null,
    icon: ((T) -> Element)? = null,
    onTap: (T) -> Unit,
) {
    add("div", "chips") {
        for (o in options) {
            button(label(o), if (isOn(o)) "chip on" else "chip") { onTap(o) }.apply {
                setAttribute("aria-pressed", isOn(o).toString())
                when {
                    icon != null -> insertBefore(icon(o), firstChild)
                    dot != null -> insertBefore(el("span", "dot") { style.background = dot(o) }, firstChild)
                }
            }
        }
    }
}

val Grenade.label get() = when (this) { Grenade.SMOKE -> "Smoke"; Grenade.FLASH -> "Flash"; Grenade.HE -> "HE"; Grenade.MOLOTOV -> "Molotov" }
val Grenade.letter get() = when (this) { Grenade.SMOKE -> "S"; Grenade.FLASH -> "F"; Grenade.HE -> "H"; Grenade.MOLOTOV -> "M" }
val Grenade.color get() = when (this) { Grenade.SMOKE -> "#B0BEC5"; Grenade.FLASH -> "#FFF176"; Grenade.HE -> "#EF5350"; Grenade.MOLOTOV -> "#FF8A65" }
val Side.label get() = when (this) { Side.T -> "T"; Side.CT -> "CT"; Side.BOTH -> "T / CT" }
val GamePhase.label get() = GamePhases.label(this)
val GamePhase.shortLabel get() = GamePhases.shortLabel(this)
val Stance.label get() = when (this) { Stance.STAND -> "Standing"; Stance.CROUCH -> "Crouching" }
val Movement.label get() = when (this) {
    Movement.STILL -> "Stand still"; Movement.JUMP -> "Jump throw"; Movement.RUN -> "Run throw"
    Movement.WALK -> "Walk throw"; Movement.RUN_JUMP -> "Run + jump throw"
}
val Click.label get() = when (this) {
    Click.LEFT -> "Left click (full throw)"; Click.RIGHT -> "Right click (short lob)"; Click.BOTH -> "Both buttons (medium)"
}
