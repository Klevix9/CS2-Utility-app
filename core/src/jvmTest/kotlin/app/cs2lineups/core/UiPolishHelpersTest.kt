package app.cs2lineups.core

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UiPolishHelpersTest {
    private fun lineup(
        id: String,
        x: Double = 0.0,
        tx: Double = 100.0,
        stance: Stance = Stance.STAND,
        movement: Movement = Movement.STILL,
        click: Click = Click.LEFT,
        placeholder: Boolean = false,
        verifiedAt: String? = null,
        mapRevision: String? = null,
    ) = Lineup(
        id = id,
        title = "Lineup $id",
        grenade = Grenade.SMOKE,
        from = WorldPos(x, 0.0),
        fromName = "Spot $id",
        target = WorldPos(tx, 1000.0),
        targetName = "Target $id",
        stance = stance,
        movement = movement,
        click = click,
        aim = Aim("Top of box"),
        placeholder = placeholder,
        verifiedAt = verifiedAt,
        mapRevision = mapRevision,
    )

    @Test
    fun `pillExplanation expands shorthand throw codes into readable text`() {
        assertEquals("Stand still, left click", QuickPicks.pillExplanation(lineup("1")))
        assertEquals("Crouch still, left click", QuickPicks.pillExplanation(lineup("2", stance = Stance.CROUCH)))
        assertEquals(
            "Crouch, jump throw, left click",
            QuickPicks.pillExplanation(lineup("3", stance = Stance.CROUCH, movement = Movement.JUMP)),
        )
        assertEquals(
            "Run throw, both mouse buttons",
            QuickPicks.pillExplanation(lineup("4", movement = Movement.RUN, click = Click.BOTH)),
        )
        assertEquals(
            "Run and jump throw, right click",
            QuickPicks.pillExplanation(lineup("5", movement = Movement.RUN_JUMP, click = Click.RIGHT)),
        )
        assertEquals(
            "Walk throw, left click",
            QuickPicks.pillExplanation(lineup("6", movement = Movement.WALK)),
        )
    }

    @Test
    fun `cardsWithTotal and allMatching expose showing X of Y and full results`() {
        val visible = (1..12).map { i -> lineup("l$i", x = i * 50.0, tx = i * 600.0) }
        val me = WorldPos(0.0, 0.0)

        val limited = QuickPicks.cardsWithTotal(visible, me, target = null, limit = QuickPicks.LIMIT)
        assertEquals(QuickPicks.LIMIT, limited.cards.size)
        assertEquals(12, limited.totalMatching)

        val simpleLimited = QuickPicks.simpleCardsWithTotal(visible, me, target = null, limit = 5)
        assertEquals(5, simpleLimited.cards.size)
        assertEquals(12, simpleLimited.totalMatching)

        val all = QuickPicks.allMatching(visible, me, target = null)
        assertEquals(12, all.size)
        assertEquals(listOf("l1", "l2", "l3"), all.take(3).map { it.lineup.id })
    }

    @Test
    fun `verification metadata round-trips and produces accurate labels`() {
        val json = Json { ignoreUnknownKeys = true }
        val unverified = lineup("u1")
        assertEquals("Unverified", unverified.verificationLabel())

        val placeholder = lineup("p1", placeholder = true)
        assertNull(placeholder.verificationLabel())

        val verified = lineup("v1", verifiedAt = "2026-12-12", mapRevision = "CS2-2026-12")
        assertEquals("Verified 2026-12-12 · CS2-2026-12", verified.verificationLabel())

        val encoded = json.encodeToString(Lineup.serializer(), verified)
        val decoded = json.decodeFromString(Lineup.serializer(), encoded)
        assertEquals(verified, decoded)
        assertTrue(decoded.isVerified)
    }
}
