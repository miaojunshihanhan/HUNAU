package com.campusbox.hunau.feature.score

import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.campusbox.hunau.app.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

// 学期列表按降序排列，缺失学期的课程仍可通过全部学期查看。
internal fun latestTerm(terms: List<Semester>) = terms.firstOrNull { it.id.isNotBlank() && it.id != "学期未知" }?.id.orEmpty()
internal data class Semester(val id: String, val name: String, val current: Boolean)
internal data class Grade(
    val name: String, val score: String, val credit: String?, val code: String?,
    val nature: String?, val attribute: String?, val exam: String?,
    val fields: Map<String, String> = emptyMap(),
    val usual: String? = fields["平时成绩"] ?: fields["平时分"] ?: fields["平时"],
    val finalExam: String? = fields["期末成绩"] ?: fields["期末分"] ?: fields["期末"],
    val points: String? = fields["绩点"] ?: fields["课程绩点"]
) {
    val failed = score in setOf("不及格", "不合格", "未通过") ||
        (score.toDoubleOrNull()?.let { it < 60 } == true)
}

internal fun List<Grade>.totalCredits(): String {
    val credits = map { it.credit?.toBigDecimalOrNull() ?: return "暂无" }
    return credits.sumOf { it }.stripTrailingZeros().toPlainString()
}

private fun JSONObject.field(key: String) =
    if (isNull(key)) null else optString(key).trim().ifEmpty { null }

private fun JSONArray.rows() = (0 until length()).map { getJSONObject(it) }

internal class ScoreApi(
    private val authorize: () -> String,
    private val post: (String, String?) -> JSONObject
) {
    @Volatile private var token: String? = null

    private fun query(semester: String?): JSONArray {
        repeat(2) { attempt ->
            try {
                val auth = token ?: authorize().also { token = it }
                val json = post(auth, semester)
                val code = json.field("code")
                if (code == "1") return if (json.isNull("data") && json.has("data")) JSONArray()
                    else json.getJSONArray("data")
                val msg = json.field("Msg") ?: json.field("msg").orEmpty()
                if (code in listOf("401", "403", "-1", "0") ||
                    msg.contains("token", true) || "登录" in msg || "失效" in msg) throw SessionExpired()
                throw JSONException("成绩查询异常")
            } catch (e: SessionExpired) {
                token = null
                if (attempt == 1) throw e
            }
        }
        error("教务认证失败")
    }

    fun semesters() = query(null).rows().mapNotNull { row ->
        val id = row.field("semesterId") ?: return@mapNotNull null
        Semester(id, row.field("semesterName") ?: id, row.field("isdqxq") == "1")
    }.distinctBy { it.id }.sortedByDescending { it.id }

    fun grades(id: String): List<Grade> {
        val data = query(id)
        if (data.length() == 0) return emptyList()
        val student = data.getJSONObject(0)
        if (student.isNull("achievement")) return emptyList()
        return student.getJSONArray("achievement").rows().map {
            Grade(it.field("courseName") ?: "未知课程", it.field("fraction") ?: "暂无",
                it.field("credit"), it.field("kcbh"), it.field("courseNature"),
                it.field("curriculumAttributes"), it.field("examinationNature"),
                usual = it.field("usualScore") ?: it.field("pscj") ?: it.field("平时成绩"),
                finalExam = it.field("finalScore") ?: it.field("qmcj") ?: it.field("期末成绩"),
                points = it.field("gradePoint") ?: it.field("jd") ?: it.field("绩点"))
        }
    }
}

internal data class CourseFilter(val query: String = "", val nature: String = "", val exam: String = "") {
    fun matches(grade: Grade): Boolean {
        val key = query.trim()
        return (grade.name.contains(key, true) || grade.code?.contains(key, true) == true) &&
            (nature.isEmpty() || nature == grade.nature) && (exam.isEmpty() || exam == grade.exam)
    }
}

private fun Exception.reason() = when (this) {
    is SessionExpired -> "教务认证已失效，请重新登录"
    is CampusException -> reason
    is ServiceHttpError -> "教务服务暂不可用（HTTP $status）"
    is IOException -> "无法连接教务系统，请检查网络后重试"
    else -> "暂时无法解析教务数据，请稍后重试"
}

internal class ScoreModel(
    private val api: ScoreApi,
    private val desktop: (() -> Transcript)? = null,
    private val loadExams: (() -> List<LevelExam>)? = null,
    private val now: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val onAuthorized: () -> Unit = {}
) : ViewModel() {
    var exams by mutableStateOf<List<LevelExam>?>(null)
        private set
    var examBusy by mutableStateOf(false)
        private set
    var examError by mutableStateOf<String?>(null)
        private set

    private var examJob: Job? = null
    var lastDesktop by mutableLongStateOf(0L)
        private set
    var lastExam by mutableLongStateOf(0L)
        private set
    private var retryJob: Job? = null
    private var failures = 0
    private var online: (() -> Boolean)? = null
    var waiting by mutableStateOf(false)
        private set

    fun monitor(connection: () -> Boolean) {
        online = connection
        if (waiting) scheduleRetry()
    }

    private fun scheduleRetry() {
        waiting = true
        val connected = online ?: return
        retryJob?.cancel()
        retryJob = viewModelScope.launch {
            delay(listOf(1L,2L,5L,10L,20L,30L)[failures.coerceAtMost(5)]*1000)
            while (!connected() || busy) delay(1000)
            failures++
            refresh(true, automatic=true)
        }
    }

    fun source(exam: Boolean): String? {
        val time = if (exam) lastExam else lastDesktop
        if (time == 0L) return if (!exam && grades != null) "移动端教务" else null
        val stamp = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
        return "电脑端教务 · 更新于 " + stamp.format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
    }

    fun resume(exam: Boolean) {
        fun stale(time: Long) = time == 0L || now() - time !in 0L until 600_000L
        if ((!waiting || online == null) && !busy && (error != null || stale(if (desktop == null) lastCourse else lastDesktop))) refresh()
        if (exam && !examBusy && (examError != null || stale(lastExam))) refreshExams()
    }

    fun pause() {
        online = null
        retryJob?.cancel()
        if (busy && transcript == null) waiting = false
        job?.cancel()
        examJob?.cancel()
        busy = false
        examBusy = false
    }

    fun refreshExams() {
        if (examBusy) return
        examBusy = true
        examError = null
        examJob = viewModelScope.launch {
            try {
                exams = withContext(io) { requireNotNull(loadExams).invoke() }
                lastExam = now()
                onAuthorized()
            } catch (e: Exception) {
                ensureActive()
                examError = e.reason()

            } finally {
                if (isActive) examBusy = false
            }
        }
    }

    var transcript by mutableStateOf<Transcript?>(null)
        private set
    private val cache = mutableMapOf<String, List<Grade>>()
    private var job: Job? = null
    private var lastCourse = 0L
    var terms by mutableStateOf(emptyList<Semester>())
        private set
    var selected by mutableStateOf<Semester?>(null)
        private set
    var grades by mutableStateOf<List<Grade>?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    init { refresh() }

    fun select(term: Semester) {
        job?.cancel()
        selected = term
        error = null
        grades = cache[term.id]
        busy = false
        if (grades == null) refresh(false)
    }

    fun refresh() {
        if (busy) return
        retryJob?.cancel()
        failures = 0
        waiting = false
        refresh(true)
    }

    private fun refresh(tryDesktop: Boolean, automatic: Boolean = false) {
        job?.cancel()
        busy = true
        error = null
        job = viewModelScope.launch {
            try {
                if (tryDesktop && desktop != null) {
                    val result = try {
                        withContext(io) { desktop() }
                    } catch (e: Exception) {
                        ensureActive()
                        if (e is LoginProblem || (e is ServiceHttpError && e.status in 401..403)) {
                            waiting = false
                            throw e
                        }
                        scheduleRetry()
                        if (automatic && grades != null) return@launch
                        if (transcript != null) throw e
                        null
                    }
                    if (result != null) {
                        waiting = false
                        failures = 0
                        val previous = selected?.id
                        val groups = result.rows.groupBy { it.fields["开课学期"]?.takeIf(String::isNotBlank) ?: "学期未知" }
                        cache.clear()
                        cache[""] = result.rows
                        cache.putAll(groups)
                        terms = listOf(Semester("", "全部学期", false)) +
                            groups.keys.sortedDescending().map { Semester(it, it, false) }
                        // 电脑端成绩默认显示最新学期，用户已经选择过的学期保持不变。
                        selected = terms.firstOrNull { it.id == previous }
                            ?: terms.first { it.id == latestTerm(terms) }
                        grades = cache[selected!!.id]
                        lastDesktop = now()
                        transcript = result
                        onAuthorized()
                        return@launch
                    }
                }
                if (selected == null) {
                    terms = withContext(io) { api.semesters() }
                    selected = terms.firstOrNull { it.current } ?: terms.firstOrNull()
                }
                val term = selected ?: return@launch
                val result = withContext(io) { api.grades(term.id) }
                cache[term.id] = result
                grades = result
                lastCourse = now()
            } catch (e: Exception) {
                ensureActive()
                // 保留最近一次电脑端成功结果，认证或网络短暂失败时仍展示历史成绩。
                // 与 iOS 一致保留刷新失败状态，已有成绩时界面仅显示悬浮提示。
                if (e is LoginProblem || e is SessionExpired && grades == null) {
                    retryJob?.cancel()
                    waiting = false
                }
                error = e.reason()
            } finally {
                if (isActive) busy = false
            }
        }
    }
}
