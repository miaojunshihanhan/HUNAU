package com.campusbox.hunau.feature.score

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.core.network.*
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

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

private fun Exception.reason() = when (this) {
    is SessionExpired -> "教务认证已失效，请重新登录"
    is CampusException -> reason
    is ServiceHttpError -> "教务服务暂不可用（HTTP $status）"
    is IOException -> "无法连接教务系统，请检查网络后重试"
    else -> "暂时无法解析教务数据，请稍后重试"
}

internal class ScoreModel(
    api: ScoreApi,
    desktop: (suspend () -> Transcript)? = null,
    private val loadExams: (() -> List<LevelExam>)? = null,
    private val now: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    saved: SavedScores? = null,
    private val persist: (SavedScores) -> Unit = {},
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
    private var online: (() -> Boolean)? = null
    var waiting by mutableStateOf(false)
        private set

    fun monitor(connection: () -> Boolean) {
        online = connection
        if (waiting && !busy) scheduleRetry()
    }

    private fun scheduleRetry() {
        val connected = online ?: return
        retryJob?.cancel()
        retryJob = viewModelScope.launch {
            // 每轮请求结束后等待一秒，自动和手动刷新走相同的电脑端授权流程。
            do { delay(1000) } while (!connected() || busy)
            if (waiting) refresh(true, automatic = true)
        }
    }

    val showProgress get() = busy && !(grades != null && (waiting || transcript == null))

    fun source(exam: Boolean) = repository.source(if (exam) lastExam else lastDesktop, !exam && grades != null)

    fun resume(exam: Boolean) {
        fun stale(time: Long) = time == 0L || now() - time !in 0L until 600_000L
        if (!exam && (!waiting || online == null) && !busy && (error != null || stale(if (!repository.supportsDesktop) lastCourse else lastDesktop))) refresh()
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
    private val repository = ScoreRepository(api, desktop)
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

    private var manualTerm = false

    init {
        if (saved != null) applyDesktop(saved)
        resume(false)
    }

    private fun applyDesktop(saved: SavedScores) {
        val previous = selected?.id
        terms = repository.accept(saved.result)
        // 自动预览的学期不能锁定随后返回的全量成绩。
        val kept = terms.firstOrNull { manualTerm && it.id == previous }
        manualTerm = kept != null
        selected = kept ?: terms.first { it.id == latestTerm(terms) }
        grades = repository.cached(requireNotNull(selected).id)
        lastDesktop = saved.stamp
        transcript = saved.result
        waiting = false
    }

    fun select(term: Semester) {
        // 移动端先返回时切换学期，切换完成后仍需继续补查电脑端。
        if (busy && repository.supportsDesktop && transcript == null && grades != null) waiting = true
        job?.cancel()
        manualTerm = true
        selected = term
        error = null
        grades = repository.cached(term.id)
        busy = false
        if (grades == null) refresh(false) else if (waiting) scheduleRetry()
    }

    fun refresh() {
        if (busy) return
        retryJob?.cancel()
        waiting = false
        refresh(true)
    }

    private suspend fun loadMobile() {
        if (!manualTerm) {
            val choices = withContext(io) { repository.semesters() }
            terms = mobileTerms(choices, now())
        }
        val candidates = if (manualTerm) listOfNotNull(selected) else terms
        for (term in candidates) {
            val rows = withContext(io) { repository.grades(term.id) }
            repository.save(term.id, rows)
            if (rows.isNotEmpty()) {
                selected = term
                grades = rows
                lastCourse = now()
                return
            }
        }
        selected = candidates.firstOrNull()
        grades = emptyList()
        lastCourse = now()
    }

    private fun refresh(tryDesktop: Boolean, automatic: Boolean = false) {
        job?.cancel()
        busy = true
        error = null
        job = viewModelScope.launch {
            // 只有首屏无数据时才错峰查询。电脑端提前失败则立即放行同一个移动端任务。
            val startMobile = CompletableDeferred<Unit>()
            val preview = if (tryDesktop && !automatic && repository.supportsDesktop && transcript == null && grades == null) {
                async {
                    withTimeoutOrNull(800) { startMobile.await() }
                    runCatching { loadMobile() }
                }
            } else null
            try {
                if (tryDesktop && repository.supportsDesktop) {
                    val result = try {
                        withContext(io) { repository.courses() }
                    } catch (e: Exception) {
                        ensureActive()
                        waiting = repository.allowsRecovery(e)
                        if (e is LoginProblem) throw e
                        if (preview != null) {
                            startMobile.complete(Unit)
                            // 移动端失败不改变电脑端对可恢复错误的判断。
                            preview.await().getOrThrow()
                            return@launch
                        }
                        if (automatic || !repository.allowFallback(transcript != null, automatic, grades != null)) {
                            if (automatic && grades != null) return@launch
                            throw e
                        }
                        null
                    }
                    if (result != null) {
                        preview?.cancel()
                        val saved = SavedScores(result, now())
                        applyDesktop(saved)
                        persist(saved)
                        onAuthorized()
                        return@launch
                    }
                }
                loadMobile()
            } catch (e: Exception) {
                ensureActive()
                // 保留最近一次电脑端成功结果，认证或网络短暂失败时仍展示历史成绩。
                // 与 iOS 一致保留刷新失败状态，已有成绩时界面仅显示悬浮提示。
                if (e is LoginProblem && !waiting) {
                    retryJob?.cancel()
                    waiting = false
                }
                error = e.reason()
            } finally {
                preview?.cancel()
                if (isActive) {
                    busy = false
                    // 等移动端查询结束后再计时，避免与回退请求并发。
                    if (waiting) scheduleRetry()
                }
            }
        }
    }
}
