package app.cs2lineups.web

/**
 * Short beep for the team timer, plus vibration where the browser has it.
 * iPhone Safari only plays WebAudio from a context created or resumed inside a tap, so the team
 * screens call [unlock] on every tap and [beep] later reuses that context.
 */
object Sound {
    private var ctx: dynamic = null

    /** Creates or resumes the audio context; call from a click/touch handler. */
    fun unlock() {
        try {
            if (ctx == null) {
                ctx = js("(typeof window.AudioContext === 'function' || typeof window.webkitAudioContext === 'function') ? new (window.AudioContext || window.webkitAudioContext)() : null")
                if (ctx == null) return
                // A silent sound inside the tap is what really unlocks output on older iPhones.
                val buf = ctx.createBuffer(1, 1, 22050)
                val src = ctx.createBufferSource()
                src.buffer = buf
                src.connect(ctx.destination)
                src.start(0)
            }
            if (ctx.state == "suspended") ctx.resume()
        } catch (e: Throwable) { ctx = null }
    }

    /** ~880 Hz for 250 ms with a soft attack and release. Silent if no tap has unlocked audio yet. */
    fun beep() {
        val c = ctx
        if (c == null) return
        try {
            if (c.state == "suspended") c.resume()
            val t = c.currentTime as Double
            val osc = c.createOscillator()
            val gain = c.createGain()
            osc.type = "sine"
            osc.frequency.value = 880
            gain.gain.setValueAtTime(0.0001, t)
            gain.gain.exponentialRampToValueAtTime(0.5, t + 0.02)
            gain.gain.exponentialRampToValueAtTime(0.0001, t + 0.25)
            osc.connect(gain)
            gain.connect(c.destination)
            osc.start(t)
            osc.stop(t + 0.27)
        } catch (_: Throwable) { }
    }

    /** Vibrates where the browser can (Android Chrome; iPhone Safari can't). */
    fun vibrate(pattern: Any) {
        if (js("typeof navigator.vibrate === 'function'") as Boolean) runCatching { kotlinx.browser.window.navigator.asDynamic().vibrate(pattern) }
    }
}
