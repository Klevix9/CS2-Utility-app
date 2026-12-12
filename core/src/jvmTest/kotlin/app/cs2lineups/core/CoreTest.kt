package app.cs2lineups.core

import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CoreTest {
    private val dataDir = File(System.getProperty("dataDir"))
    private val dust2 = MapParser.parse(File(dataDir, "maps/de_dust2.json").readText())

    @Test
    fun `every bundled map parses and the radar centre is inside it`() {
        val files = File(dataDir, "maps").listFiles { f -> f.extension == "json" }!!
        assertEquals(7, files.size)
        for (f in files) {
            val m = MapParser.parse(f.readText())
            assertEquals(f.nameWithoutExtension, m.id)
            val (u, v) = RadarProjection(m.radar).toRadar(RadarProjection(m.radar).toWorld(0.5, 0.5))
            assertTrue(abs(u - 0.5) < 1e-9 && abs(v - 0.5) < 1e-9)
        }
    }

    @Test
    fun `bundled lineups have unique ids, sit on the radar and recorded ones have setpos and setang`() {
        for (f in File(dataDir, "maps").listFiles { f -> f.extension == "json" }!!) {
            val m = MapParser.parse(f.readText())
            val proj = RadarProjection(m.radar)
            assertEquals(m.lineups.size, m.lineups.map { it.id }.toSet().size, "duplicate ids in ${f.name}")
            for (l in m.lineups) {
                for (p in listOf(l.from, l.target)) {
                    val (u, v) = proj.toRadar(p)
                    assertTrue(u in 0.0..1.0 && v in 0.0..1.0, "${l.id} is off the ${m.id} radar")
                }
                if (!l.placeholder) {
                    assertTrue(l.fromZ != null && l.aim.pitch != null && l.aim.yaw != null, "${l.id} lacks setpos/setang")
                    assertTrue(l.aim.description.isNotBlank(), "${l.id} has no aim text")
                }
            }
        }
        val real = File(dataDir, "maps").listFiles { f -> f.extension == "json" }!!
            .associate { it.nameWithoutExtension to MapParser.parse(it.readText()).lineups.count { l -> !l.placeholder } }
        assertTrue(real.values.all { it >= 20 }, "every map ships real lineups: $real")
    }

    @Test
    fun `bundled radar images are square at sizePx`() {
        for (f in File(dataDir, "maps").listFiles { f -> f.extension == "json" }!!) {
            val r = MapParser.parse(f.readText()).radar
            val img = File(dataDir, r.image).takeIf { it.exists() } ?: continue
            val bi = javax.imageio.ImageIO.read(img)!!
            assertEquals(r.sizePx to r.sizePx, bi.width to bi.height, img.name)
        }
    }

    @Test
    fun `projection round-trips`() {
        val proj = RadarProjection(dust2.radar)
        val p = WorldPos(123.0, -456.0)
        val (u, v) = proj.toRadar(p)
        val back = proj.toWorld(u, v)
        assertTrue(abs(back.x - p.x) < 1e-6 && abs(back.y - p.y) < 1e-6)
    }

    @Test
    fun `radar corners match overview params`() {
        val proj = RadarProjection(dust2.radar)
        assertEquals(WorldPos(-2476.0, 3239.0), proj.toWorld(0.0, 0.0))
    }

    @Test
    fun `finder filters by grenade and sorts by distance`() {
        val tapped = WorldPos(-1950.0, 1280.0) // upper tunnels
        val smokes = LineupFinder.near(dust2, tapped, Grenade.SMOKE)
        assertTrue(smokes.isNotEmpty())
        assertTrue(smokes.all { it.lineup.grenade == Grenade.SMOKE })
        assertEquals(smokes.sortedBy { it.distance }, smokes)
    }

    @Test
    fun `finder respects max distance`() {
        val far = LineupFinder.near(dust2, WorldPos(2000.0, -1200.0), maxDistance = 100.0)
        assertTrue(far.isEmpty())
    }

    @Test
    fun `json round-trips`() {
        assertEquals(dust2, MapParser.parse(MapParser.encode(dust2)))
    }
}

class GetposTest {
    @Test
    fun `parses getpos output`() {
        val r = Getpos.parse("setpos -1950.031250 1280.500000 -32.000000;setang -12.540000 88.100006 0.000000")!!
        assertEquals(WorldPos(-1950.03125, 1280.5), r.pos)
        assertEquals(-12.54, r.pitch)
        assertEquals(88.100006, r.yaw)
    }

    @Test
    fun `rejects other text`() {
        assertEquals(null, Getpos.parse("hello"))
    }
}

class TargetsTest {
    private fun lineup(id: String, g: Grenade, from: WorldPos, to: WorldPos, name: String = id) = Lineup(
        id = id, title = id, grenade = g, from = from, fromName = "x",
        target = to, targetName = name, aim = Aim("a"),
    )

    @Test
    fun `groups nearby landing spots of the same grenade`() {
        val ls = listOf(
            lineup("a", Grenade.SMOKE, WorldPos(0.0, 0.0), WorldPos(1000.0, 1000.0), "B doors"),
            lineup("b", Grenade.SMOKE, WorldPos(500.0, 0.0), WorldPos(1100.0, 1050.0), "B doors"),
            lineup("c", Grenade.FLASH, WorldPos(0.0, 0.0), WorldPos(1000.0, 1000.0)),
            lineup("d", Grenade.SMOKE, WorldPos(0.0, 0.0), WorldPos(3000.0, 3000.0)),
        )
        val ts = Targets.group(ls)
        assertEquals(3, ts.size)
        val doors = ts.single { it.name == "B doors" }
        assertEquals(listOf("a", "b"), doors.lineups.map { it.id })
    }

    @Test
    fun `throw options are sorted by distance from me`() {
        val t = Targets.group(listOf(
            lineup("far", Grenade.SMOKE, WorldPos(2000.0, 0.0), WorldPos(0.0, 1000.0)),
            lineup("near", Grenade.SMOKE, WorldPos(100.0, 0.0), WorldPos(0.0, 1000.0)),
        )).single()
        assertEquals(listOf("near", "far"), Targets.throwOptions(t, WorldPos(0.0, 0.0)).map { it.lineup.id })
        assertTrue(Targets.reachable(t, WorldPos(0.0, 0.0)))
        assertTrue(!Targets.reachable(t, WorldPos(-5000.0, 0.0)))
    }
}

class ExchangeTest {
    private val l = Lineup(
        id = "user-1", title = "t", grenade = Grenade.FLASH, from = WorldPos(1.0, 2.0), fromName = "a",
        target = WorldPos(3.0, 4.0), targetName = "b", aim = Aim("aim"),
    )

    @Test
    fun `round trips an export`() {
        val parsed = LineupExchange.decode(LineupExchange.encode("de_dust2", listOf(l)))
        assertEquals("de_dust2", parsed.mapId)
        assertEquals(listOf(l), parsed.lineups)
    }

    @Test
    fun `round trips walkthrough fields`() {
        val w = l.copy(video = "videos/x.mp4", positionHint = "Back into the corner")
        val parsed = LineupExchange.decode(LineupExchange.encode("de_dust2", listOf(w)))
        assertEquals("de_dust2", parsed.mapId)
        assertEquals(listOf(w), parsed.lineups)
    }

    @Test
    fun `reads a bare list and a map file`() {
        val dataDir = java.io.File(System.getProperty("dataDir"))
        val mapText = java.io.File(dataDir, "maps/de_dust2.json").readText()
        val parsedMap = LineupExchange.decode(mapText)
        assertEquals("de_dust2", parsedMap.mapId)
        assertTrue(parsedMap.lineups.isNotEmpty())
        val bareList = "[" + LineupExchange.encode("x", listOf(l)).substringAfter("[").substringBeforeLast("]") + "]"
        val parsedLegacy = LineupExchange.decode(bareList)
        assertEquals(null, parsedLegacy.mapId)
        assertEquals(1, parsedLegacy.lineups.size)
    }

    @Test
    fun `rejects junk`() {
        kotlin.test.assertFailsWith<IllegalArgumentException> { LineupExchange.decode("hello") }
    }
}

class FilterTest {
    private fun l(id: String, g: Grenade, side: Side, title: String, placeholder: Boolean = false, z: Double? = null) = Lineup(
        id = id, title = title, grenade = g, side = side, from = WorldPos(0.0, 0.0), fromName = "Spot $id", fromZ = z,
        target = WorldPos(1.0, 1.0), targetName = "B Site", aim = Aim("corner"), placeholder = placeholder,
    )
    private val all = listOf(
        l("a", Grenade.SMOKE, Side.T, "B doors smoke"),
        l("b", Grenade.FLASH, Side.CT, "Short flash"),
        l("c", Grenade.SMOKE, Side.BOTH, "Window smoke", placeholder = true),
    )

    @Test fun `default filter keeps everything`() {
        assertTrue(LineupFilter().isDefault)
        assertEquals(3, LineupFilter().apply(all).size)
    }

    @Test fun `filters by grenade and side, both-side lineups always match`() {
        assertEquals(listOf("a", "c"), LineupFilter(grenades = setOf(Grenade.SMOKE)).apply(all).map { it.id })
        assertEquals(listOf("b", "c"), LineupFilter(side = Side.CT).apply(all).map { it.id })
    }

    @Test fun `query needs every word and ignores case`() {
        assertEquals(listOf("a"), LineupFilter(query = "DOORS smoke").apply(all).map { it.id })
        assertEquals(3, LineupFilter(query = "b site").apply(all).size)
        assertTrue(LineupFilter(query = "nothing").apply(all).isEmpty())
    }

    @Test fun `favourites and unrecorded`() {
        assertEquals(listOf("b"), LineupFilter(favouritesOnly = true).apply(all, setOf("b")).map { it.id })
        assertEquals(listOf("a", "b"), LineupFilter(includeUnrecorded = false).apply(all).map { it.id })
    }

    @Test fun `favourites toggle, encode, decode and prune`() {
        val f = Favourites.toggle(emptySet(), "x")
        assertEquals(emptySet(), Favourites.toggle(f, "x"))
        assertEquals(setOf("a", "b"), Favourites.decode(Favourites.encode(setOf("b", "a"))))
        assertEquals(emptySet(), Favourites.decode(null))
        assertEquals(setOf("a"), Favourites.prune(setOf("a", "gone"), all))
    }

    @Test fun `practice command is available only when fully recorded`() {
        val plain = l("a", Grenade.SMOKE, Side.T, "t")
        assertEquals(null, LineupSteps.setposCommand(plain))
        assertEquals(3, LineupSteps.of(plain).size)
        val rec = plain.copy(fromZ = -32.0, aim = Aim("corner", pitch = -12.5, yaw = 88.0), notes = "Jump early")
        assertEquals("setpos 0 0 -32;setang -12.50 88 0", LineupSteps.setposCommand(rec))
        assertEquals(4, LineupSteps.of(rec).size)
    }

    @Test fun `nuke has a lower level split by height`() {
        val dataDir = java.io.File(System.getProperty("dataDir"))
        val nuke = MapParser.parse(java.io.File(dataDir, "maps/de_nuke.json").readText())
        assertTrue(nuke.radar.hasLowerLevel)
        assertTrue(java.io.File(dataDir, nuke.radar.lowerImage!!).exists())
        assertEquals(Level.LOWER, l("a", Grenade.SMOKE, Side.T, "t", z = -600.0).fromLevel(nuke.radar))
        assertEquals(Level.UPPER, l("a", Grenade.SMOKE, Side.T, "t", z = -100.0).fromLevel(nuke.radar))
        assertEquals(Level.UPPER, l("a", Grenade.SMOKE, Side.T, "t").fromLevel(nuke.radar))
    }

    @Test fun `playlists round-trip, dedupe, follow recordings and find same-spot throws`() {
        val p = Playlists.add(Playlists.add(Playlist("p", "B exec", listOf("a")), "c"), "a")
        assertEquals(listOf("a", "c"), p.lineupIds)
        assertEquals(listOf(p), Playlists.decode(Playlists.encode(listOf(p))))
        assertEquals(emptyList(), Playlists.decode(null))
        assertEquals(emptyList(), Playlists.decode("not json"))
        assertEquals(listOf("c"), Playlists.remove(p, "a").lineupIds)
        val recorded = all[2].copy(id = "user-1", placeholder = false, replaces = "c")
        val ids = Playlists.resolve(p.copy(lineupIds = p.lineupIds + "gone"), all + recorded).map { it.id }
        assertEquals(listOf("a", "user-1"), ids)
        val far = all[1].copy(id = "far", from = WorldPos(500.0, 0.0))
        assertEquals(listOf("b", "c"), Playlists.sameSpot(all[0], all + far).map { it.id })
        val below = all[1].copy(id = "below", fromZ = -400.0)
        assertEquals(emptyList(), Playlists.sameSpot(all[0].copy(fromZ = 0.0), listOf(below)))
        assertTrue(Playlists.contains(p, recorded))
        assertEquals(listOf("a"), Playlists.without(p, recorded).lineupIds)
    }
}

class PracticeConfigTest {
    @Test fun `script lists every command once`() {
        val lines = PracticeConfig.script().lines()
        assertEquals(PracticeConfig.commands.size, lines.size)
        assertEquals(lines.size, lines.toSet().size)
        assertTrue(lines.first() == "sv_cheats 1")
    }
}

class CloudMergeTest {
    private fun l(id: String, title: String) =
        Lineup(id = id, title = title, grenade = Grenade.SMOKE, from = WorldPos(0.0, 0.0), fromName = "", target = WorldPos(1.0, 1.0), targetName = "", aim = Aim(""))

    @Test fun `sign-in merge keeps both sides and prefers this device on the same id`() {
        val merged = CloudMerge.lineups(
            local = listOf(l("a", "phone"), l("b", "phone")),
            remote = listOf(l("b", "cloud"), l("c", "cloud")),
        )
        assertEquals(listOf("a", "b", "c"), merged.map { it.id }.sorted())
        assertEquals("phone", merged.first { it.id == "b" }.title)
    }
}

class SetposFormatTest {
    @Test fun `setpos keeps whole numbers bare and rounds others to two decimals`() {
        val l = Lineup(
            id = "x", title = "", grenade = Grenade.SMOKE, from = WorldPos(-160.025, 887.0), fromName = "",
            fromZ = -71.65, target = WorldPos(0.0, 0.0), targetName = "", aim = Aim("", pitch = -50.0, yaw = 5.5),
        )
        assertEquals("setpos -160.03 887 -71.65;setang -50 5.50 0", LineupSteps.setposCommand(l))
    }
}

class LineupCardsTest {
    private val l = Lineup(
        id = "x", title = "Xbox", grenade = Grenade.SMOKE, from = WorldPos(1.0, 2.0), fromName = "T spawn",
        fromZ = 10.0, target = WorldPos(0.0, 0.0), targetName = "Xbox", stance = Stance.CROUCH,
        movement = Movement.JUMP, click = Click.LEFT, aim = Aim("Top of the antenna", pitch = -10.0, yaw = 90.0),
        positionHint = "Back into the corner", notes = "Jump bind",
    )

    @Test fun `three cards in order location, aim, throw`() {
        val c = LineupCards.of(l)
        assertEquals(listOf(InstructionCard.Kind.LOCATION, InstructionCard.Kind.AIM, InstructionCard.Kind.THROW), c.map { it.kind })
        assertEquals("Go to T spawn", c[0].headline)
        assertEquals(listOf("Back into the corner"), c[0].lines)
        assertEquals("setpos 1 2 10;setang -10 90 0", c[0].command)
        assertEquals("Crouch, then aim", c[1].headline)
        assertEquals(listOf("Top of the antenna"), c[1].lines)
        assertEquals("Crouch · left click · jump throw", c[2].headline)
        assertEquals(listOf("Hold left click, then jump and release to throw.", "Lands at Xbox", "Jump bind"), c[2].lines)
    }

    @Test fun `unrecorded aim says so and has no command`() {
        val c = LineupCards.of(l.copy(aim = Aim(""), fromZ = null))
        assertEquals(null, c[0].command)
        assertEquals(listOf("No aim point recorded yet"), c[1].lines)
    }
}
