package com.anees.novamobile.sync

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.anees.novamobile.BuildConfig
import com.anees.novamobile.data.api.RetrofitClient
import com.anees.novamobile.data.local.LocalStore
import com.anees.novamobile.data.model.MediaCard
import com.anees.novamobile.data.model.MediaType
import com.anees.novamobile.data.repository.MediaRepository
import kotlinx.coroutines.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Account sync, modelled on CloudStream's sync layer: one interface, each service plugged in.
 * Movies & series → Trakt (exact TMDB ids). Anime → AniList / MyAnimeList (exact ids via ani.zip).
 * Pushes that fail (offline, server down) wait in a saved queue and are retried on the next sync.
 */
interface SyncService {
    val name: String
    val configured: Boolean                    // client id present in local.properties
    fun loggedIn(): Boolean
    fun login(activity: Activity)
    fun logout()
    suspend fun markWatched(card: MediaCard, season: Int, episode: Int): Boolean
    suspend fun setListed(card: MediaCard, listed: Boolean): Boolean
    suspend fun pull(ctx: Context) {}          // import remote watchlist / watched state
}

object Sync {
    private const val TAG = "NovaSync"
    // Calls here throw when offline: one left uncaught on this scope used to take the whole app down
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> Log.w(TAG, "sync task failed: $e") })
    private val queueLock = Any()
    val repo = MediaRepository()
    val services: List<SyncService> = listOf(TraktSync, AniListSync, MalSync)

    data class Pending(val kind: String, val card: MediaCard, val season: Int = 0, val episode: Int = 0, val listed: Boolean = true)

    /** A movie or episode passed 90%. */
    fun watched(card: MediaCard, season: Int, episode: Int) = push(Pending("watched", card, season, episode))

    /** Added to / removed from My List. */
    fun listed(card: MediaCard, listed: Boolean) = push(Pending("list", card, listed = listed))

    private fun push(p: Pending) {
        if (services.none { it.loggedIn() }) return
        scope.launch {
            // An older change of the same title still waiting (added offline, now removed) would undo this one later
            synchronized(queueLock) {
                val q = LocalStore.syncQueue()
                val rest = q.filterNot { sameSubject(it, p) }
                if (rest.size != q.size) LocalStore.saveSyncQueue(rest)
            }
            if (!send(p)) synchronized(queueLock) { LocalStore.saveSyncQueue((LocalStore.syncQueue() + p).takeLast(300)) }
        }
    }

    internal fun sameSubject(a: Pending, b: Pending) = a.kind == b.kind && a.card.type == b.card.type && a.card.id == b.card.id &&
        a.season == b.season && a.episode == b.episode

    // Every account gets the update even when an earlier one fails (AniList down must not hold back MAL)
    private suspend fun send(p: Pending): Boolean = services.filter { it.loggedIn() && handles(it, p.card) }.map { s ->
        runCatching { if (p.kind == "watched") s.markWatched(p.card, p.season, p.episode) else s.setListed(p.card, p.listed) }
            .onFailure { Log.w(TAG, "${s.name}: ${it.message}") }.getOrDefault(false)
    }.all { it }

    private fun handles(s: SyncService, c: MediaCard) = if (s === TraktSync) c.type != MediaType.ANIME else c.type == MediaType.ANIME

    /** App start / "Sync now": retry the queue, then import from every connected account. */
    fun syncNow(ctx: Context, done: (() -> Unit)? = null) = scope.launch {
        // (still queued when its turn comes: a newer change may have replaced it)
        val sent = LocalStore.syncQueue().filter { it in LocalStore.syncQueue() && send(it) }
        // Take out only what went through: a push that failed while this ran has queued itself meanwhile, and
        // writing back the list read at the start dropped it
        if (sent.isNotEmpty()) synchronized(queueLock) { LocalStore.saveSyncQueue(LocalStore.syncQueue().toMutableList().apply { sent.forEach { remove(it) } }) }
        services.filter { it.loggedIn() }.forEach { s -> runCatching { s.pull(ctx) }.onFailure { Log.w(TAG, "${s.name} pull: ${it.message}") } }
        LocalStore.setLastSync(System.currentTimeMillis())
        withContext(Dispatchers.Main) { done?.invoke() }
    }

    /** OAuth redirects come back as novamobile://<service>… */
    fun handleRedirect(ctx: Context, uri: Uri): Boolean = when (uri.host) {
        "anilist" -> AniListSync.onRedirect(uri).also { if (it) syncNow(ctx) }
        "mal" -> { scope.launch { if (MalSync.onRedirect(uri)) syncNow(ctx) }; true }
        else -> false
    }

    // ── small HTTP helpers ────────────────────────────────────────────────────
    internal fun http(req: Request): Pair<Int, String> =
        RetrofitClient.base.newCall(req).execute().use { it.code to (it.body?.string() ?: "") }

    internal val JSON = "application/json".toMediaType()
    internal fun json(o: Any) = o.toString().toRequestBody(JSON)
    internal fun open(activity: Activity, url: String) = activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    /**
     * Login CSRF guard: a redirect only counts while a login this app started is in flight (10 min),
     * and its `state` must match when the service echoes it.
     */
    internal fun newState(service: String): String {
        val st = java.util.UUID.randomUUID().toString().replace("-", "")
        LocalStore.setSyncToken("${service}_state", "$st:${System.currentTimeMillis()}")
        return st
    }

    internal fun checkState(service: String, got: String?): Boolean {
        val saved = LocalStore.syncToken("${service}_state") ?: return false
        LocalStore.setSyncToken("${service}_state", null)
        val (st, at) = saved.split(":").let { it[0] to (it.getOrNull(1)?.toLongOrNull() ?: 0L) }
        if (System.currentTimeMillis() - at > 10 * 60_000) return false
        return got != null && got == st
    }
}

// ── Trakt: device-code login (enter a code at trakt.tv/activate) ──────────────
object TraktSync : SyncService {
    override val name = "Trakt"
    private const val API = "https://api.trakt.tv"
    override val configured get() = BuildConfig.TRAKT_ID.isNotEmpty()   // PKCE-only apps get no secret; device flow works without it
    override fun loggedIn() = LocalStore.syncToken("trakt") != null
    override fun logout() = LocalStore.setSyncToken("trakt", null)

    private fun req(path: String) = Request.Builder().url(API + path)
        .header("Content-Type", "application/json").header("trakt-api-version", "2").header("trakt-api-key", BuildConfig.TRAKT_ID)
        .apply { LocalStore.syncToken("trakt")?.let { header("Authorization", "Bearer $it") } }

    /** Starts device login; [show] receives (code, url) to display; polls until approved. */
    fun startDeviceLogin(show: (String, String) -> Unit, done: (Boolean) -> Unit) = Sync.scope.launch {
        // Offline, or an answer that isn't what Trakt documents: "didn't work", not an exception on the sync scope
        val ok = try { deviceLogin(show) } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("NovaSync", "Trakt login: $e"); false }
        withContext(Dispatchers.Main) { done(ok) }
    }

    private suspend fun deviceLogin(show: (String, String) -> Unit): Boolean {
        val (code, body) = Sync.http(req("/oauth/device/code").post(Sync.json(JSONObject().put("client_id", BuildConfig.TRAKT_ID))).build())
        if (code != 200) return false
        val o = JSONObject(body)
        withContext(Dispatchers.Main) { show(o.getString("user_code"), o.getString("verification_url")) }
        val deadline = System.currentTimeMillis() + o.getLong("expires_in") * 1000
        while (System.currentTimeMillis() < deadline) {
            delay(o.optLong("interval", 5) * 1000)
            // One dropped poll (a network blip while the code is being typed in) isn't the end of the login
            val (c, b) = runCatching { Sync.http(req("/oauth/device/token").post(Sync.json(JSONObject()
                .put("code", o.getString("device_code")).put("client_id", BuildConfig.TRAKT_ID)
                .apply { if (BuildConfig.TRAKT_SECRET.isNotEmpty()) put("client_secret", BuildConfig.TRAKT_SECRET) })).build()) }.getOrNull() ?: continue
            if (c == 200) { LocalStore.setSyncToken("trakt", JSONObject(b).getString("access_token")); return true }
            if (c == 404 || c == 409 || c == 410 || c == 418) break
        }
        return false
    }

    override fun login(activity: Activity) {}   // device flow is started from Settings (shows the code)

    private fun item(card: MediaCard, season: Int, episode: Int): JSONObject {
        val ids = JSONObject().put("ids", JSONObject().put("tmdb", card.tmdbId ?: card.id))
        return if (card.type == MediaType.MOVIE) JSONObject().put("movies", JSONArray().put(ids))
        else JSONObject().put("shows", JSONArray().put(ids.put("seasons", JSONArray().put(JSONObject().put("number", season)
            .put("episodes", JSONArray().put(JSONObject().put("number", episode)))))))
    }

    override suspend fun markWatched(card: MediaCard, season: Int, episode: Int) =
        Sync.http(req("/sync/history").post(Sync.json(item(card, season, episode))).build()).first in 200..299

    override suspend fun setListed(card: MediaCard, listed: Boolean): Boolean {
        val ids = JSONObject().put("ids", JSONObject().put("tmdb", card.tmdbId ?: card.id))
        val body = JSONObject().put(if (card.type == MediaType.MOVIE) "movies" else "shows", JSONArray().put(ids))
        return Sync.http(req(if (listed) "/sync/watchlist" else "/sync/watchlist/remove").post(Sync.json(body)).build()).first in 200..299
    }

    /** Watchlist → My List; watched episodes → episode progress (✓ Watched). */
    override suspend fun pull(ctx: Context) {
        val (c, b) = Sync.http(req("/sync/watchlist").get().build())
        if (c == 200) JSONArray(b).let { arr ->
            val have = LocalStore.watchlist().map { it.type to it.id }.toSet()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i); val type = o.optString("type")
                // A listed season or episode carries its own id, not the show's: looked up as a show it added some other title
                if (type != "movie" && type != "show") continue
                val tmdb = o.optJSONObject(type)?.optJSONObject("ids")?.optInt("tmdb")?.takeIf { it > 0 } ?: continue   // no TMDB id reads as 0
                // Already in My List: its details were fetched again on every sync
                if ((if (type == "movie") MediaType.MOVIE else MediaType.SERIES) to tmdb in have) continue
                val card = if (type == "movie") Sync.repo.getMovieDetail(tmdb) else Sync.repo.getSeriesDetail(tmdb)?.first
                if (card != null && !LocalStore.inWatchlist(card)) LocalStore.toggleWatchlist(card, notify = false)
            }
        }
        val (c2, b2) = Sync.http(req("/sync/watched/shows").get().build())
        if (c2 == 200) JSONArray(b2).let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val tmdb = o.optJSONObject("show")?.optJSONObject("ids")?.optInt("tmdb")?.takeIf { it > 0 } ?: continue
                val seasons = o.optJSONArray("seasons") ?: continue
                for (s in 0 until seasons.length()) {
                    val so = seasons.getJSONObject(s); val eps = so.getJSONArray("episodes")
                    for (e in 0 until eps.length())
                        LocalStore.setEpisodeProgress("SERIES:$tmdb", so.getInt("number"), eps.getJSONObject(e).getInt("number"), 1f)
                }
            }
        }
    }
}

// ── AniList: implicit grant (token comes back in the redirect) ────────────────
object AniListSync : SyncService {
    override val name = "AniList"
    override val configured get() = BuildConfig.ANILIST_ID.isNotEmpty()
    override fun loggedIn() = LocalStore.syncToken("anilist") != null
    override fun logout() = LocalStore.setSyncToken("anilist", null)
    override fun login(activity: Activity) =
        Sync.open(activity, "https://anilist.co/api/v2/oauth/authorize?client_id=${BuildConfig.ANILIST_ID}&response_type=token&state=${Sync.newState("anilist")}")

    fun onRedirect(uri: Uri): Boolean {
        val frag = Uri.parse("x://x?" + (uri.fragment ?: ""))
        val token = frag.getQueryParameter("access_token") ?: return false
        if (!Sync.checkState("anilist", frag.getQueryParameter("state") ?: uri.getQueryParameter("state"))) return false
        LocalStore.setSyncToken("anilist", token); return true
    }

    private fun gql(query: String, vars: JSONObject): Pair<Int, String> = Sync.http(Request.Builder().url("https://graphql.anilist.co")
        .header("Authorization", "Bearer ${LocalStore.syncToken("anilist")}").header("Accept", "application/json")
        .post(Sync.json(JSONObject().put("query", query).put("variables", vars))).build())

    private const val SAVE = "mutation(\$id:Int,\$p:Int,\$s:MediaListStatus){SaveMediaListEntry(mediaId:\$id,progress:\$p,status:\$s){id}}"

    private class Entry(val id: Int, val status: String, val progress: Int)

    /** The user's list entry for [mediaId]; null when it isn't on their list. Throws on a network/auth failure. */
    private fun entry(mediaId: Int): Entry? {
        val (vc, vb) = gql("{Viewer{id}}", JSONObject())
        if (vc != 200) throw java.io.IOException("AniList $vc")
        val uid = JSONObject(vb).getJSONObject("data").getJSONObject("Viewer").getInt("id")
        val (c, b) = gql("query(\$u:Int,\$m:Int){MediaList(userId:\$u,mediaId:\$m){id status progress}}", JSONObject().put("u", uid).put("m", mediaId))
        if (c == 404) return null   // AniList answers "not found" for media not on the list
        if (c != 200) throw java.io.IOException("AniList $c")
        val ml = JSONObject(b).optJSONObject("data")?.optJSONObject("MediaList") ?: return null
        return Entry(ml.getInt("id"), ml.optString("status"), ml.optInt("progress"))
    }

    override suspend fun markWatched(card: MediaCard, season: Int, episode: Int): Boolean {
        val id = card.aniListId ?: card.id
        // Rewatching an earlier episode must not lower progress or reopen a completed show
        val cur = runCatching { entry(id) }.getOrElse { return false }
        if (cur != null && (cur.status == "COMPLETED" || cur.progress >= episode)) return true
        val done = card.episodes != null && episode >= card.episodes!!
        return gql(SAVE, JSONObject().put("id", id).put("p", episode).put("s", if (done) "COMPLETED" else "CURRENT")).first == 200
    }

    override suspend fun setListed(card: MediaCard, listed: Boolean): Boolean {
        val id = card.aniListId ?: card.id
        if (listed) return gql(SAVE, JSONObject().put("id", id).put("s", "PLANNING")).first == 200
        // Removed from My List: drop the Planning entry, or the next pull brings it straight back (watching ones stay)
        val cur = runCatching { entry(id) }.getOrElse { return false } ?: return true
        if (cur.status != "PLANNING") return true
        return gql("mutation(\$id:Int){DeleteMediaListEntry(id:\$id){deleted}}", JSONObject().put("id", cur.id)).first == 200
    }

    /** Planning list → My List; watching progress → episode progress. */
    override suspend fun pull(ctx: Context) {
        val (vc, vb) = gql("{Viewer{id}}", JSONObject())
        if (vc != 200) return
        val uid = JSONObject(vb).getJSONObject("data").getJSONObject("Viewer").getInt("id")
        val (c, b) = gql("query(\$u:Int){MediaListCollection(userId:\$u,type:ANIME,status_in:[PLANNING,CURRENT]){lists{entries{status progress media{id}}}}}", JSONObject().put("u", uid))
        if (c != 200) return
        val lists = JSONObject(b).getJSONObject("data").getJSONObject("MediaListCollection").getJSONArray("lists")
        for (l in 0 until lists.length()) {
            val entries = lists.getJSONObject(l).getJSONArray("entries")
            for (e in 0 until entries.length()) {
                val en = entries.getJSONObject(e); val id = en.getJSONObject("media").getInt("id")
                if (en.getString("status") == "PLANNING") Sync.repo.getAnimeDetail(id)?.let { if (!LocalStore.inWatchlist(it)) LocalStore.toggleWatchlist(it, notify = false) }
                else LocalStore.setEpisodesWatched("ANIME:$id", 1, en.optInt("progress"))
            }
        }
    }
}

// ── MyAnimeList: PKCE (plain) code flow ───────────────────────────────────────
object MalSync : SyncService {
    override val name = "MyAnimeList"
    override val configured get() = BuildConfig.MAL_ID.isNotEmpty()
    override fun loggedIn() = LocalStore.syncToken("mal") != null
    override fun logout() = LocalStore.setSyncToken("mal", null)

    override fun login(activity: Activity) {
        // The verifier is this login's secret (plain PKCE), so not from a guessable generator
        val abc = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~"
        val rnd = java.security.SecureRandom()
        val verifier = (1..96).map { abc[rnd.nextInt(abc.length)] }.joinToString("")
        LocalStore.setSyncToken("mal_verifier", verifier)
        Sync.open(activity, "https://myanimelist.net/v1/oauth2/authorize?response_type=code&client_id=${BuildConfig.MAL_ID}" +
            "&code_challenge=$verifier&code_challenge_method=plain&redirect_uri=novamobile://mal&state=${Sync.newState("mal")}")
    }

    suspend fun onRedirect(uri: Uri): Boolean {
        val code = uri.getQueryParameter("code") ?: return false
        if (!Sync.checkState("mal", uri.getQueryParameter("state"))) return false
        val body = okhttp3.FormBody.Builder().add("client_id", BuildConfig.MAL_ID).add("grant_type", "authorization_code")
            .add("code", code).add("code_verifier", LocalStore.syncToken("mal_verifier") ?: "").add("redirect_uri", "novamobile://mal").build()
        val (c, b) = Sync.http(Request.Builder().url("https://myanimelist.net/v1/oauth2/token").post(body).build())
        if (c != 200) return false
        LocalStore.setSyncToken("mal", JSONObject(b).getString("access_token")); return true
    }

    private suspend fun malId(card: MediaCard): Int? = Sync.repo.animeMapping(card.aniListId ?: card.id)?.mappings?.malId

    private fun put(id: Int, form: okhttp3.FormBody) = Sync.http(Request.Builder().url("https://api.myanimelist.net/v2/anime/$id/my_list_status")
        .header("Authorization", "Bearer ${LocalStore.syncToken("mal")}").put(form).build()).first == 200

    /** (status, watched episodes) on the user's list; null = not listed. Throws on a network/auth failure. */
    private fun listStatus(id: Int): Pair<String, Int>? {
        val (c, b) = Sync.http(Request.Builder().url("https://api.myanimelist.net/v2/anime/$id?fields=my_list_status")
            .header("Authorization", "Bearer ${LocalStore.syncToken("mal")}").build())
        if (c != 200) throw java.io.IOException("MAL $c")
        val st = JSONObject(b).optJSONObject("my_list_status") ?: return null
        return st.optString("status") to st.optInt("num_episodes_watched")
    }

    override suspend fun markWatched(card: MediaCard, season: Int, episode: Int): Boolean {
        val id = malId(card) ?: return true
        // Rewatching an earlier episode must not lower progress or reopen a completed show
        val cur = runCatching { listStatus(id) }.getOrElse { return false }
        if (cur != null && (cur.first == "completed" || cur.second >= episode)) return true
        val done = card.episodes != null && episode >= card.episodes!!
        return put(id, okhttp3.FormBody.Builder().add("status", if (done) "completed" else "watching").add("num_watched_episodes", episode.toString()).build())
    }

    override suspend fun setListed(card: MediaCard, listed: Boolean): Boolean {
        val id = malId(card) ?: return true
        if (listed) return put(id, okhttp3.FormBody.Builder().add("status", "plan_to_watch").build())
        // Removed from My List: drop a Plan to Watch entry so a pull can't bring it back (watching ones stay)
        val cur = runCatching { listStatus(id) }.getOrElse { return false } ?: return true
        if (cur.first != "plan_to_watch") return true
        val c = Sync.http(Request.Builder().url("https://api.myanimelist.net/v2/anime/$id/my_list_status")
            .header("Authorization", "Bearer ${LocalStore.syncToken("mal")}").delete().build()).first
        return c == 200 || c == 404
    }
}
