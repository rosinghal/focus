package app.focus.android

import app.focus.core.CLICKUP_HIGH_PRIORITY
import app.focus.core.CLICKUP_TASKS_TTL_MS
import app.focus.core.ClickUpTask
import app.focus.core.closingStatus
import app.focus.core.dueTasks
import app.focus.core.isOpenTask
import app.focus.core.matchTasks
import app.focus.core.parseTaskTitle
import app.focus.core.startOfDayMs
import app.focus.core.todayDueDate
import app.focus.core.tomorrowDueDate
import app.focus.core.words
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId

private const val API = "https://api.clickup.com/api/v2"
private const val SEARCH_PAGES = 3
private const val DUE_PAGES = 50
private const val DEFAULT_FILTER = "order_by=updated"

/** Blocking calls: run them off the main thread. */
class ClickUpClient(private val token: String, private val teamId: String, private val listId: String) {
    private var userId: String? = null
    private val cache = HashMap<String, Pair<Long, List<ClickUpTask>>>()

    private fun request(path: String, method: String = "GET", body: JSONObject? = null): JSONObject {
        val connection = URL(API + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Authorization", token)
            connection.setRequestProperty("Content-Type", "application/json")
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("ClickUp returned $code")
            return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    fun me(): String = userId ?: request("/user").getJSONObject("user").get("id").toString().also { userId = it }

    fun refresh() = cache.clear()

    private fun toTask(raw: JSONObject): ClickUpTask {
        val tags = raw.optJSONArray("tags")
        return ClickUpTask(
            id = raw.get("id").toString(),
            name = raw.optString("name"),
            url = raw.optString("url"),
            list = raw.optJSONObject("list")?.optString("name").orEmpty(),
            status = raw.optJSONObject("status")?.optString("status").orEmpty(),
            due = raw.optString("due_date").toLongOrNull(),
            priority = raw.optJSONObject("priority")?.optString("id")?.toIntOrNull(),
            tags = (0 until (tags?.length() ?: 0)).mapNotNull { tags?.optJSONObject(it)?.optString("name")?.lowercase()?.takeIf { name -> name.isNotEmpty() } },
        )
    }

    private fun assigned(filter: String, pages: Int): List<ClickUpTask> {
        cache[filter]?.let { (at, tasks) -> if (System.currentTimeMillis() - at < CLICKUP_TASKS_TTL_MS) return tasks }
        val id = URLEncoder.encode(me(), "UTF-8")
        val found = mutableListOf<ClickUpTask>()
        for (page in 0 until pages) {
            val result = request("/team/$teamId/task?page=$page&assignees[]=$id&subtasks=true&$filter")
            val raw = result.optJSONArray("tasks") ?: JSONArray()
            for (index in 0 until raw.length()) {
                val task = raw.getJSONObject(index)
                val status = task.optJSONObject("status")
                if (isOpenTask(status?.optString("status").orEmpty(), status?.optString("type").orEmpty())) found += toTask(task)
            }
            if (!(result.has("last_page") && !result.optBoolean("last_page", true))) break
        }
        cache[filter] = System.currentTimeMillis() to found
        return found
    }

    /** Without a searchable goal, it lists what is due today or overdue. */
    fun search(goal: String, now: Long, zone: ZoneId): List<ClickUpTask> {
        val query = parseTaskTitle(goal).name
        if (words(query).isNotEmpty()) return matchTasks(query, assigned(DEFAULT_FILTER, SEARCH_PAGES))
        val tomorrow = startOfDayMs(Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1), zone)
        return dueTasks(assigned("order_by=due_date&due_date_lt=$tomorrow", DUE_PAGES), now, zone)
    }

    fun createTask(title: String, now: Long, zone: ZoneId): ClickUpTask {
        check(listId.isNotEmpty()) { "no-list" }
        val parsed = parseTaskTitle(title)
        val user = me()
        val body = JSONObject()
            .put("name", parsed.name)
            .put("assignees", JSONArray().put(user.toLongOrNull() ?: user))
            .put("due_date", todayDueDate(now, zone))
            .put("due_date_time", false)
        if (parsed.tags.isNotEmpty()) body.put("tags", JSONArray(parsed.tags))
        val task = toTask(request("/list/$listId/task", "POST", body))
        cache.clear()
        return task
    }

    fun completeTask(taskId: String) {
        val task = request("/task/$taskId")
        val statuses = request("/list/${task.getJSONObject("list").get("id")}").optJSONArray("statuses") ?: JSONArray()
        val status = closingStatus((0 until statuses.length()).map { statuses.getJSONObject(it).let { s -> s.optString("status") to s.optString("type") } })
        checkNotNull(status) { "no-closing-status" }
        request("/task/$taskId", "PUT", JSONObject().put("status", status))
        cache.clear()
    }

    fun postponeTask(taskId: String, now: Long, zone: ZoneId) {
        request("/task/$taskId", "PUT", JSONObject().put("due_date", tomorrowDueDate(now, zone)).put("due_date_time", false))
        cache.clear()
    }

    /** Unstarring clears the priority, so an urgent task ends up with none. */
    fun setStarred(taskId: String, starred: Boolean) {
        request("/task/$taskId", "PUT", JSONObject().put("priority", if (starred) CLICKUP_HIGH_PRIORITY else JSONObject.NULL))
        cache.clear()
    }
}
