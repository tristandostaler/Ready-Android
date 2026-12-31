package com.example.mesh

import com.example.data.repository.MessageIds
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress

/** The Hub's `server/messages.mjs`, as far as phones need it. */
internal class FakeHub {
    val devices = LinkedHashMap<String, JSONObject>()
    val messages = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
    val files = HashMap<String, Pair<JSONObject, ByteArray>>()
    val people = LinkedHashMap<String, JSONObject>()
    val key = "11".repeat(16)
    /** Seconds since each person was heard from. */
    val ago = HashMap<String, Long>()
    private var rev = 0L
    /** Null: a Hub before 1.72. Else, for each person, how far they read each conversation. */
    var reads: HashMap<String, MutableMap<String, Long>>? = HashMap()
    val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/api") { x ->
            val body = x.requestBody.readBytes()
            val (code, answer) = synchronized(this@FakeHub) { runCatching { answer(x.requestMethod, x.requestURI.path.removePrefix("/api"), x.requestURI.query.orEmpty(), body) }.getOrElse { 500 to "{}".toByteArray() } }
            x.sendResponseHeaders(code, answer.size.toLong().let { if (it == 0L) -1 else it })
            x.responseBody.use { it.write(answer) }
        }
        start()
    }
    val url = "http://127.0.0.1:${server.address.port}"

    private fun who() = JSONArray(devices.values.map { d -> JSONObject().put("name", d.getString("name")).put("ago", ago[d.getString("name")] ?: 0).put("radio", d.optString("mesh_key").ifEmpty { JSONObject.NULL }).put("radio_name", d.optString("mesh_name").ifEmpty { JSONObject.NULL }) })
    private fun channel() = JSONObject().put("name", "Family").put("key", key)
    private fun answer(method: String, path: String, query: String, body: ByteArray): Pair<Int, ByteArray> {
        fun ok(o: JSONObject) = 200 to o.toString().toByteArray()
        return when {
            path.startsWith("/people/") -> { val id = path.substringAfterLast('/'); if (method == "PUT") people[id] = JSONObject(String(body)) else people.remove(id); ok(JSONObject()) }
            path.startsWith("/messages/devices/") -> { val id = path.substringAfterLast('/'); if (method == "PUT") devices[id] = JSONObject(String(body)) else devices.remove(id); ok(JSONObject().put("people", who()).put("channel", channel())) }
            path == "/messages/files" -> { val id = "%032x".format(files.size + 1); val f = JSONObject().put("id", id).put("name", query.substringAfter("name=")).put("mime", "image/jpeg").put("size", body.size); files[id] = f to body; ok(f) }
            path.startsWith("/messages/files/") -> 200 to files.getValue(path.substringAfterLast('/')).second
            path == "/messages/read" -> {
                val b = JSONObject(String(body))
                val mine = (reads ?: return 404 to "{}".toByteArray()).getOrPut(MessageIds.personKey(devices.getValue(b.getString("device")).getString("name"))) { HashMap() }
                b.getJSONObject("reads").let { r -> r.keys().forEach { mine[it] = maxOf(mine[it] ?: 0, r.getLong(it)) } }
                ok(JSONObject())
            }
            method == "POST" -> {
                val b = JSONObject(String(body))
                val d = devices[b.getString("device")] ?: return 409 to "{}".toByteArray()
                val from = b.optString("from").ifEmpty { d.getString("name") }
                val to = b.optString("to").ifEmpty { null }
                val f = b.optString("file").ifEmpty { null }?.let { files.getValue(it).first }
                val uid = MessageIds.uid(from, to != null, b.getLong("time"), if (f != null) "file:${b.getString("file_tag")}" else b.getString("text"))
                val old = messages.find { it.getString("uid") == uid }
                if (old == null || f != null && f.getInt("size") > old.getJSONObject("file").getInt("size")) {
                    messages.remove(old)
                    messages += JSONObject().put("rev", ++rev).put("uid", uid).put("from", from).put("to", to ?: JSONObject.NULL).put("time", b.getLong("time")).put("text", b.optString("text")).put("via", b.optString("via", "hub"))
                        .put("file", f?.let { JSONObject(it.toString()).put("tag", b.getString("file_tag")) } ?: JSONObject.NULL)
                }
                ok(JSONObject())
            }
            else -> {
                val q = query.split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
                val me = MessageIds.personKey((devices[q["device"]] ?: return 409 to "{}".toByteArray()).getString("name"))
                val mine = messages.filter { it.getLong("rev") > q.getValue("after").toLong() && (it.isNull("to") || MessageIds.personKey(it.getString("to")) == me || MessageIds.personKey(it.getString("from")) == me) }
                ok(JSONObject().put("rev", rev).put("more", false).put("messages", JSONArray(mine)).apply { reads?.let { put("reads", JSONObject(it[me].orEmpty() as Map<*, *>)) } }.put("people", who()).put("channel", channel()))
            }
        }
    }
}
