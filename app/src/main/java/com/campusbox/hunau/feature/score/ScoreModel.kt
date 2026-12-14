package com.campusbox.hunau.feature.score

import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.campusbox.hunau.app.SessionExpired
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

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

internal class ScoreModel(
    private val api: ScoreApi,
    private val desktop: (() -> Transcript)? = null,
    private val loadExams: (() -> List<LevelExam>)? = null,
    private val onAuthorized: () -> Unit = {}
) : ViewModel() {
    var exams by mutableStateOf<List<LevelExam>?>(null)
        private set
    var examBusy by mutableStateOf(false)
        private set
    var examError by mutableStateOf<String?>(null)
        private set

    fun refreshExams() {
        if (examBusy) return
        examBusy = true
        examError = null
        viewModelScope.launch {
            try {
                exams = withContext(Dispatchers.IO) { requireNotNull(loadExams).invoke() }
                onAuthorized()
            } catch (e: Exception) {
                ensureActive()
                examError = when (e) {
                    is SessionExpired -> "电脑端教务认证已失效，请重新登录"
                    is IOException -> "无法连接教务系统，请检查网络后重试"
                    else -> "等级考试成绩加载失败，请稍后重试"
                }
            } finally {
                examBusy = false
            }
        }
    }

    var transcript by mutableStateOf<Transcript?>(null)
        private set
    private val cache = mutableMapOf<String, List<Grade>>()
    private var job: Job? = null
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

    fun refresh() = refresh(true)

    private fun refresh(tryDesktop: Boolean) {
        job?.cancel()
        busy = true
        error = null
        job = viewModelScope.launch {
            try {
                if (tryDesktop && desktop != null) {
                    val result = try {
                        // The desktop CAS/WebVPN flow may need one extra round trip on a
                        // cold start while its cookies are being established. Retrying
                        // here prevents the first screen from silently falling back to
                        // the mobile transcript, which used to require an app restart.
                        withContext(Dispatchers.IO) {
                            var last: Exception? = null
                            repeat(2) { attempt ->
                                try {
                                    return@withContext desktop()
                                } catch (e: Exception) {
                                    last = e
                                    if (attempt == 0) Thread.sleep(250)
                                }
                            }
                            throw (last ?: SessionExpired())
                        }
                    } catch (e: Exception) {
                        ensureActive()
                        if (transcript != null) throw e
                        null
                    }
                    if (result != null) {
                        val previous = selected?.id
                        val groups = result.rows.groupBy { it.fields["开课学期"] ?: "学期未知" }
                        cache.clear()
                        cache[""] = result.rows
                        cache.putAll(groups)
                        terms = listOf(Semester("", "全部学期", false)) +
                            groups.keys.sortedDescending().map { Semester(it, it, false) }
                        selected = terms.firstOrNull { it.id == previous } ?: terms.first()
                        grades = cache[selected!!.id]
                        transcript = result
                        onAuthorized()
                        return@launch
                    }
                }
                if (selected == null) {
                    terms = withContext(Dispatchers.IO) { api.semesters() }
                    selected = terms.firstOrNull { it.current } ?: terms.firstOrNull()
                }
                val term = selected ?: return@launch
                val result = withContext(Dispatchers.IO) { api.grades(term.id) }
                cache[term.id] = result
                grades = result
            } catch (e: Exception) {
                ensureActive()
                error = when (e) {
                    is SessionExpired -> "教务认证已失效，请重新登录"
                    is IOException -> "无法连接教务系统，请检查网络后重试"
                    else -> "教务数据获取失败，请稍后重试"
                }
            } finally {
                if (isActive) busy = false
            }
        }
    }
}
