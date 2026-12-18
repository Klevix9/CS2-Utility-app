package app.cs2lineups.web

import app.cs2lineups.core.Grenade
import kotlinx.browser.document
import org.w3c.dom.Element
import org.w3c.dom.HTMLElement

/** Inline SVG icons (Material Icons paths, 24×24), so buttons don't rely on unicode symbols that render differently per device. */
object Icons {
    const val GRENADE_SMOKE = "M6.5 18h11.2a3.8 3.8 0 0 0 .55-7.56A5.5 5.5 0 0 0 7.4 8.75 4.2 4.2 0 0 0 6.5 18z"
    const val GRENADE_FLASH = "M12 2L13.8 8.2L18.8 5.2L15.8 10.2L22 12L15.8 13.8L18.8 18.8L13.8 15.8L12 22L10.2 15.8L5.2 18.8L8.2 13.8L2 12L8.2 10.2L5.2 5.2L10.2 8.2Z"
    const val GRENADE_MOLOTOV = "M13.5 2.5C13.9 6.2 10.5 7.8 10.2 10.6C9.1 9.8 8.7 8.4 8.9 7C6.4 8.9 5 11.7 5 14.3C5 18.3 8.1 21.5 12 21.5C15.9 21.5 19 18.3 19 14.3C19 10.3 16.8 5.6 13.5 2.5ZM12 19C10.1 19 8.7 17.6 8.7 15.8C8.7 14.4 9.5 13.4 10.8 12.6C10.9 13.8 11.7 14.4 12.4 14.5C12.1 12.8 13.1 11.2 14.3 10.2C15.1 11.6 15.5 13.5 15.5 15.2C15.5 17.4 13.9 19 12 19Z"
    const val GRENADE_HE = "M9.5 4.5H15.6L19 7.8L17.6 9.2L15 6.8H14V8.4C16.4 9.1 18 11.5 18 14.4C18 18.1 15.4 21 12 21C8.6 21 6 18.1 6 14.4C6 11.5 7.6 9.1 10 8.4V6.8H9.5V4.5ZM7.2 5.4A1.9 1.9 0 1 0 7.2 9.2A1.9 1.9 0 1 0 7.2 5.4ZM7.2 6.5A0.8 0.8 0 1 1 7.2 8.1A0.8 0.8 0 1 1 7.2 6.5Z"
    const val MENU = "M3 18h18v-2H3v2zm0-5h18v-2H3v2zm0-7v2h18V6H3z"
    const val SEARCH = "M15.5 14h-.79l-.28-.27C15.41 12.59 16 11.11 16 9.5 16 5.91 13.09 3 9.5 3S3 5.91 3 9.5 5.91 16 9.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19l-4.99-5zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14z"
    const val CLOSE = "M19 6.41L17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z"
    const val BACK = "M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z"
    const val SETTINGS = "M19.14 12.94c.04-.3.06-.61.06-.94 0-.32-.02-.64-.07-.94l2.03-1.58c.18-.14.23-.41.12-.61l-1.92-3.32c-.12-.22-.37-.29-.59-.22l-2.39.96c-.5-.38-1.03-.7-1.62-.94l-.36-2.54c-.04-.24-.24-.41-.48-.41h-3.84c-.24 0-.43.17-.47.41l-.36 2.54c-.59.24-1.13.57-1.62.94l-2.39-.96c-.22-.08-.47 0-.59.22L2.74 8.87c-.12.21-.08.47.12.61l2.03 1.58c-.05.3-.09.63-.09.94s.02.64.07.94l-2.03 1.58c-.18.14-.23.41-.12.61l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.47-.41l.36-2.54c.59-.24 1.13-.56 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32c.12-.22.07-.47-.12-.61l-2.01-1.58zM12 15.6c-1.98 0-3.6-1.62-3.6-3.6s1.62-3.6 3.6-3.6 3.6 1.62 3.6 3.6-1.62 3.6-3.6 3.6z"
    const val STAR = "M12 17.27L18.18 21l-1.64-7.03L22 9.24l-7.19-.61L12 2 9.19 8.63 2 9.24l5.46 4.73L5.82 21z"
    const val STAR_BORDER = "M22 9.24l-7.19-.62L12 2 9.19 8.63 2 9.24l5.46 4.73L5.82 21 12 17.27 18.18 21l-1.63-7.03L22 9.24zM12 15.4l-3.76 2.27 1-4.28-3.32-2.88 4.38-.38L12 6.1l1.71 4.04 4.38.38-3.32 2.88 1 4.28L12 15.4z"
    const val PLAY = "M8 5v14l11-7z"
    const val REFRESH = "M17.65 6.35C16.2 4.9 14.21 4 12 4c-4.42 0-7.99 3.58-7.99 8s3.57 8 7.99 8c3.73 0 6.84-2.55 7.73-6h-2.08c-.82 2.33-3.04 4-5.65 4-3.31 0-6-2.69-6-6s2.69-6 6-6c1.66 0 3.14.69 4.22 1.78L13 11h7V4l-2.35 2.35z"
    const val ADD = "M19 13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z"
    const val PLAYLIST = "M3 10h11v2H3zm0-4h11v2H3zm0 8h7v2H3zm13-1v8l6-4z"
    const val BOLT = "M11 21h-1l1-7H7.5c-.58 0-.57-.32-.38-.66.19-.34.05-.08.07-.12C8.48 10.94 10.42 7.54 13 3h1l-1 7h3.5c.49 0 .56.33.47.51l-.07.15C12.96 17.55 11 21 11 21z"
    const val UPLOAD = "M9 16h6v-6h4l-7-7-7 7h4zm-4 2h14v2H5z"
    const val DOWNLOAD = "M19 9h-4V3H9v6H5l7 7 7-7zM5 18v2h14v-2H5z"
    const val GROUP = "M16 11c1.66 0 2.99-1.34 2.99-3S17.66 5 16 5c-1.66 0-3 1.34-3 3s1.34 3 3 3zm-8 0c1.66 0 2.99-1.34 2.99-3S9.66 5 8 5C6.34 5 5 6.34 5 8s1.34 3 3 3zm0 2c-2.33 0-7 1.17-7 3.5V19h14v-2.5c0-2.33-4.67-3.5-7-3.5zm8 0c-.29 0-.62.02-.97.05 1.16.84 1.97 1.97 1.97 3.45V19h6v-2.5c0-2.33-4.67-3.5-7-3.5z"
    const val ACCOUNT = "M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm0 3c1.66 0 3 1.34 3 3s-1.34 3-3 3-3-1.34-3-3 1.34-3 3-3zm0 14.2c-2.5 0-4.71-1.28-6-3.22.03-1.99 4-3.08 6-3.08 1.99 0 5.97 1.09 6 3.08-1.29 1.94-3.5 3.22-6 3.22z"
    const val EDIT = "M3 17.25V21h3.75L17.81 9.94l-3.75-3.75L3 17.25zM20.71 7.04c.39-.39.39-1.02 0-1.41l-2.34-2.34c-.39-.39-1.02-.39-1.41 0l-1.83 1.83 3.75 3.75 1.83-1.83z"
    const val DELETE = "M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z"
    const val COPY = "M16 1H4c-1.1 0-2 .9-2 2v14h2V3h12V1zm3 4H8c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h11c1.1 0 2-.9 2-2V7c0-1.1-.9-2-2-2zm0 16H8V7h11v14z"
    const val TUNE = "M3 17v2h6v-2H3zM3 5v2h10V5H3zm10 16v-2h8v-2h-8v-2h-2v6h2zM7 9v2H3v2h4v2h2V9H7zm14 4v-2H11v2h10zm-6-4h2V7h4V5h-4V3h-2v6z"
    const val RECORD = "M12 6a6 6 0 1 0 0 12 6 6 0 1 0 0-12z"
    const val EXPAND = "M16.59 8.59L12 13.17 7.41 8.59 6 10l6 6 6-6z"
    const val NEXT = "M10 6L8.59 7.41 13.17 12l-4.58 4.59L10 18l6-6z"
    const val PREV = "M15.41 7.41L14 6l-6 6 6 6 1.41-1.41L10.83 12z"
    const val LOCATION_OFF = "M12 6.5c1.38 0 2.5 1.12 2.5 2.5 0 .74-.33 1.39-.83 1.85l3.63 3.63c.98-1.86 1.7-3.8 1.7-5.48 0-3.87-3.13-7-7-7-1.98 0-3.76.83-5.04 2.15l3.19 3.19c.46-.52 1.11-.84 1.85-.84zm4.37 9.6l-4.63-4.63-.11-.11L3.27 3 2 4.27l3.18 3.18C5.07 7.95 5 8.47 5 9c0 5.25 7 13 7 13s1.67-1.85 3.38-4.35L18.73 21 20 19.73l-3.63-3.63z"

    /** An `<svg>` with one path, coloured by the surrounding text colour. */
    fun svg(path: String, size: Int = 24): Element {
        val ns = "http://www.w3.org/2000/svg"
        val s = document.createElementNS(ns, "svg")
        s.setAttribute("viewBox", "0 0 24 24")
        s.setAttribute("width", "$size"); s.setAttribute("height", "$size")
        s.setAttribute("aria-hidden", "true"); s.setAttribute("focusable", "false")
        s.setAttribute("class", "ic")
        s.appendChild(document.createElementNS(ns, "path").apply {
            setAttribute("d", path)
            setAttribute("fill", "currentColor")
            setAttribute("fill-rule", "evenodd")
        })
        return s
    }

    fun grenadePath(g: Grenade): String = when (g) {
        Grenade.SMOKE -> GRENADE_SMOKE
        Grenade.FLASH -> GRENADE_FLASH
        Grenade.HE -> GRENADE_HE
        Grenade.MOLOTOV -> GRENADE_MOLOTOV
    }

    fun grenadeSvg(g: Grenade, size: Int = 16, color: String = g.color): Element =
        svg(grenadePath(g), size).apply {
            setAttribute("class", "ic gic")
            (this as? HTMLElement)?.style?.color = color
        }
}

/** Icon-only button; [label] is read out by screen readers. */
fun HTMLElement.iconButton(path: String, label: String, cls: String = "icon", onClick: () -> Unit): HTMLElement =
    add("button", cls) {
        setAttribute("type", "button"); setAttribute("aria-label", label); setAttribute("title", label)
        appendChild(Icons.svg(path))
        addEventListener("click", { onClick() })
    }

/** Puts [path] as the icon of an existing element (e.g. buttons declared in index.html). */
fun HTMLElement.setIcon(path: String, size: Int = 24) {
    clear(); appendChild(Icons.svg(path, size))
}
