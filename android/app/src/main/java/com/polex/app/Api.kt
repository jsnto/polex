package com.polex.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Tiny OkHttp-based REST client. All calls are blocking; run on Dispatchers.IO. */
object Api {

    data class Result(val code: Int, val body: String)

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .build()

    private val JSON = "application/json".toMediaType()

    /** Bearer token set by the login flow; sent on every request when non-null. */
    @Volatile
    var authToken: String? = null

    fun request(method: String, url: String, json: String? = null): Result {
        val body = json?.toRequestBody(JSON)
        val builder = Request.Builder()
            .url(url)
            .method(method, body)
            .header("Content-Type", "application/json")
        authToken?.let { builder.header("Authorization", "Bearer $it") }
        val req = builder.build()
        client.newCall(req).execute().use { resp ->
            return Result(resp.code, resp.body?.string() ?: "")
        }
    }

    fun get(url: String): Result = request("GET", url)
    fun post(url: String, json: String = "{}"): Result = request("POST", url, json)
    fun put(url: String, json: String): Result = request("PUT", url, json)
    fun delete(url: String): Result = request("DELETE", url)

    /**
     * Runs a blocking call on the IO dispatcher; connection-level failures
     * become Result(-1, message) instead of escaping as exceptions, so
     * callers can branch on [Result.code] alone.
     */
    suspend fun safe(block: () -> Result): Result =
        withContext(Dispatchers.IO) {
            try {
                block()
            } catch (e: Exception) {
                Result(-1, e.message ?: "connection failed")
            }
        }

    /**
     * GET /api/version → the backend's build stamp + API contract version
     * (see [parseBackendBuild]), or null when the backend is unreachable
     * or the response is unusable (non-200, non-JSON object). A reachable
     * backend that predates the stamp (the old `{"version": "…"}` shape)
     * parses to an all-null [BackendBuild] — "known reachable, unknown
     * build", which the settings footer renders as "unknown" instead of
     * "unreachable". Null (fetch failure) is NOT a contract gap.
     */
    suspend fun getBackendBuild(context: Context): BackendBuild? {
        val r = safe { request("GET", "${base(context)}/api/version") }
        if (r.code != 200) return null
        return parseBackendBuild(r.body)
    }

    /** POSTs a WOL magic packet for a server; callers check [Result.code] + [parseOk]. */
    suspend fun sendWol(context: Context, serverId: Int): Result =
        safe { post("${base(context)}/api/servers/$serverId/wol") }

    /** POSTs a clean SSH shutdown for a server; callers check [Result.code] + [parseOk]. */
    suspend fun sendShutdown(context: Context, serverId: Int): Result =
        safe { post("${base(context)}/api/servers/$serverId/shutdown") }

    fun base(context: Context): String = Prefs.base(context).trim().trimEnd('/')
}
