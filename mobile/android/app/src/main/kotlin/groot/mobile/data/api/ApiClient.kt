package groot.mobile.data.api

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit

/** The server said no: [code] is the HTTP status, [error] the `{ "error": … }` code if any. */
class HttpException(val code: Int, val error: String?) : IOException("HTTP $code ${error.orEmpty()}")

data class Change(val id: String, val rev: Long, val seq: Long, val deleted: Boolean, val data: ByteArray?)

data class ChangesPage(val changes: List<Change>, val cursor: Long, val more: Boolean)

sealed interface WriteResult {
    data class Ok(val rev: Long, val seq: Long) : WriteResult
    data class Conflict(val rev: Long, val deleted: Boolean, val data: ByteArray?) : WriteResult
}

/** The server API (DESIGN.md §5). An interface so sync can be tested against a fake. */
interface DiaryApi {
    /** The key check, or null on a fresh server. */
    fun vault(): ByteArray?
    fun putVault(keycheck: ByteArray)
    fun changes(since: Long, limit: Int = 200): ChangesPage
    fun putRecord(id: String, baseRev: Long, data: ByteArray, blobIds: List<String>): WriteResult
    fun deleteRecord(id: String, baseRev: Long): WriteResult
    /** Size of a stored blob, or null. */
    fun headBlob(id: String): Long?
    fun putBlob(id: String, file: File)
    fun getBlob(id: String, to: File)
}

class ApiClient internal constructor(
    private val base: String,
    private val token: String,
    private val http: OkHttpClient,
    @Suppress("UNUSED_PARAMETER") exactUrl: Unit,
) : DiaryApi {
    constructor(baseUrl: String, token: String, client: OkHttpClient = defaultClient) : this(normalizeUrl(baseUrl), token, client, Unit)

    private val b64 = Base64.getEncoder()
    private val unb64 = Base64.getDecoder()
    private val json = "application/json".toMediaType()

    private fun req(path: String) = Request.Builder().url(base + path).header("Authorization", "Bearer $token")

    private inline fun <T> call(r: Request, ok: Set<Int> = setOf(200), f: (Response) -> T): T =
        http.newCall(r).execute().use { res ->
            if (res.code !in ok) {
                val err = runCatching { JSONObject(res.body.string()).optString("error") }.getOrNull()
                throw HttpException(res.code, err)
            }
            f(res)
        }

    override fun vault(): ByteArray? = http.newCall(req("/v1/vault").get().build()).execute().use { res ->
        when (res.code) {
            404 -> null
            200 -> unb64.decode(JSONObject(res.body.string()).getString("keycheck"))
            else -> throw HttpException(res.code, null)
        }
    }

    override fun putVault(keycheck: ByteArray) {
        val body = JSONObject().put("keycheck", b64.encodeToString(keycheck)).toString().toRequestBody(json)
        call(req("/v1/vault").put(body).build()) {}
    }

    override fun changes(since: Long, limit: Int): ChangesPage =
        call(req("/v1/changes?since=$since&limit=$limit").get().build()) { res ->
            val o = JSONObject(res.body.string())
            val arr: JSONArray = o.getJSONArray("changes")
            ChangesPage(
                changes = (0 until arr.length()).map { i ->
                    val c = arr.getJSONObject(i)
                    Change(
                        id = c.getString("id"),
                        rev = c.getLong("rev"),
                        seq = c.getLong("seq"),
                        deleted = c.optBoolean("deleted"),
                        data = if (c.isNull("data")) null else unb64.decode(c.getString("data")),
                    )
                },
                cursor = o.getLong("cursor"),
                more = o.optBoolean("more"),
            )
        }

    private fun writeResult(res: Response): WriteResult {
        val o = JSONObject(res.body.string())
        return if (res.code == 409) {
            WriteResult.Conflict(o.getLong("rev"), o.optBoolean("deleted"), if (o.isNull("data")) null else unb64.decode(o.getString("data")))
        } else {
            WriteResult.Ok(o.getLong("rev"), o.optLong("seq"))
        }
    }

    override fun putRecord(id: String, baseRev: Long, data: ByteArray, blobIds: List<String>): WriteResult {
        val body = JSONObject()
            .put("base_rev", baseRev)
            .put("data", b64.encodeToString(data))
            .put("blob_ids", JSONArray(blobIds))
            .toString().toRequestBody(json)
        return call(req("/v1/records/$id").put(body).build(), setOf(200, 409), ::writeResult)
    }

    override fun deleteRecord(id: String, baseRev: Long): WriteResult =
        http.newCall(req("/v1/records/$id?base_rev=$baseRev").delete().build()).execute().use { res ->
            when (res.code) {
                200, 409 -> writeResult(res)
                404 -> WriteResult.Ok(baseRev, 0) // already gone
                else -> throw HttpException(res.code, null)
            }
        }

    override fun headBlob(id: String): Long? = http.newCall(req("/v1/blobs/$id").head().build()).execute().use { res ->
        when (res.code) {
            200 -> res.header("Content-Length")?.toLongOrNull() ?: 0
            404 -> null
            else -> throw HttpException(res.code, null)
        }
    }

    override fun putBlob(id: String, file: File) {
        call(req("/v1/blobs/$id").put(file.asRequestBody("application/octet-stream".toMediaType())).build(), setOf(200, 201)) {}
    }

    override fun getBlob(id: String, to: File) {
        call(req("/v1/blobs/$id").get().build()) { res ->
            val tmp = File(to.parentFile, to.name + ".part")
            res.body.byteStream().use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
            if (!tmp.renameTo(to)) throw IOException("rename failed")
        }
    }

    companion object {
        val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.MINUTES)
            .build()

        /** `mimmi.tailnet.ts.net` → `https://mimmi.tailnet.ts.net`. HTTPS only (P4). */
        fun normalizeUrl(input: String): String {
            var s = input.trim().trimEnd('/')
            if (s.startsWith("http://")) s = "https://" + s.removePrefix("http://")
            if (!s.startsWith("https://")) s = "https://$s"
            return s
        }
    }
}
