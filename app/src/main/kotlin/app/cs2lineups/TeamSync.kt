package app.cs2lineups

import app.cs2lineups.core.TeamGroup
import app.cs2lineups.core.TeamMember
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Server calls for team groups (supabase/groups.sql). No Android types, so it stays easy to check. */
class TeamSync(private val client: SupabaseClient) {

    fun userId(): String? = client.auth.currentUserOrNull()?.id

    /** The restored session's user, once the saved session has loaded. */
    suspend fun awaitUser(): String? {
        client.auth.awaitInitialization()
        return userId()
    }

    /** The signed-in player, or a new anonymous one so friends can join without an email code. */
    suspend fun ensureSignedIn(): String {
        client.auth.awaitInitialization()
        client.auth.currentUserOrNull()?.let { return it.id }
        client.auth.signInAnonymously()
        return client.auth.currentUserOrNull()!!.id
    }

    suspend fun create(name: String): String =
        client.postgrest.rpc("create_group", buildJsonObject { put("p_name", name) }).decodeAs<String>()

    suspend fun join(code: String, name: String): String =
        client.postgrest.rpc("join_group", buildJsonObject { put("p_code", code); put("p_name", name) }).decodeAs<String>()

    suspend fun leave(groupId: String) {
        client.postgrest.rpc("leave_group", buildJsonObject { put("p_group", groupId) })
    }

    suspend fun kick(groupId: String, userId: String) {
        client.postgrest.rpc("kick_member", buildJsonObject { put("p_group", groupId); put("p_user", userId) })
    }

    /** Leader only. [executeId] null clears the call. */
    suspend fun call(groupId: String, mapId: String?, executeId: String?, assignments: Map<String, String>) {
        client.postgrest.rpc("call_execute", buildJsonObject {
            put("p_group", groupId)
            put("p_map", mapId?.let(::JsonPrimitive) ?: JsonNull)
            put("p_execute", executeId?.let(::JsonPrimitive) ?: JsonNull)
            put("p_assignments", JsonObject(assignments.mapValues { JsonPrimitive(it.value) }))
        })
    }

    /** Leader: GO in 5 seconds; every phone counts down to its own throws. */
    suspend fun startTimer(groupId: String) {
        client.postgrest.rpc("start_timer", buildJsonObject { put("p_group", groupId) })
    }

    /** Server clock minus this phone's clock, in ms, so countdowns line up across phones. */
    suspend fun clockOffsetMs(): Long {
        val before = System.currentTimeMillis()
        val server = parseTime(client.postgrest.rpc("server_time").decodeAs<String>())
        val after = System.currentTimeMillis()
        return server - (before + after) / 2
    }

    /** The group this player is in (a player is in at most one), if any. */
    suspend fun myGroupId(userId: String): String? =
        client.postgrest.from("group_members").select(Columns.list("group_id")) {
            filter { eq("user_id", userId) }
        }.decodeList<GroupRef>().firstOrNull()?.groupId

    /** The group and its members in join order; null group if it's gone or we're no longer in it. */
    suspend fun load(groupId: String): Pair<TeamGroup?, List<TeamMember>> {
        val group = client.postgrest.from("groups").select { filter { eq("id", groupId) } }.decodeSingleOrNull<TeamGroup>()
            ?: return null to emptyList()
        val members = client.postgrest.from("group_members").select {
            filter { eq("group_id", groupId) }
            order("joined_at", Order.ASCENDING)
        }.decodeList<TeamMember>()
        return group to members
    }

    /** Emits whenever the group row changes (calls, joins, leaves). Collect while the app is open. */
    fun changes(groupId: String): Flow<Unit> = flow {
        val channel = client.channel("group-$groupId")
        val events = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
            table = "groups"
            filter("id", FilterOperator.EQ, groupId)
        }
        channel.subscribe()
        try {
            emitAll(events.map { })
        } finally {
            withContext(NonCancellable) { client.realtime.removeChannel(channel) }
        }
    }

    companion object {
        /** A Postgres timestamptz as PostgREST sends it, to epoch ms. */
        fun parseTime(s: String): Long = java.time.OffsetDateTime.parse(s.replace(' ', 'T')).toInstant().toEpochMilli()
    }

    @Serializable
    private data class GroupRef(@SerialName("group_id") val groupId: String)
}
