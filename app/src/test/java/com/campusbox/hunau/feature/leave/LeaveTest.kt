package com.campusbox.hunau.feature.leave

import okhttp3.MultipartBody

import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.*
import org.junit.Test

class LeaveTest {
    @Test fun editOriginalAndReturned() {
        val pending = LeaveRecord(mapOf("ID" to "42", "SHZT" to "0", "LXMC" to "事假",
            "KSSJ" to "2026-12-12 12:00:00", "JSSJ" to "2026-12-12 14:00:00",
            "LXR" to "联系人", "LXRDH" to "13800000000", "QJSY" to "原事由"))
        for (row in listOf(pending, pending.withDetail(mapOf("SHZT" to "9", "SHJGMC" to "被退回")))) {
            assertTrue(row.canEdit)
            val f = Draft(listOf(Choice("1","事假")),emptyList(),FormSpec(),row)
            assertEquals("原事由",f.reason)
            f.reason = "新事由"
            f.length = 0 to 2
            assertEquals("Update",f.fields()["operationType"])
            val encoded = okio.Buffer()
            leaveBody(f.fields(), null).writeTo(encoded)
            val body = encoded.readUtf8()
            assertTrue(body.contains("pathFile"))
            assertFalse(body.contains("pathFile_upload_file_hid_input"))
            assertEquals("42",f.fields()["id"])
            assertEquals("新事由",f.fields()["qjsy"])
        }
        assertFalse(pending.withDetail(mapOf("SHZT" to "8")).canEdit)
        assertFalse(pending.withDetail(mapOf("SHZT" to "9","SHJGMC" to "已通过")).canEdit)
    }

    @Test fun approvedLabelAndDownloadStayTogetherAfterDetailMerge() {
        val row = LeaveRecord(mapOf("ID" to "42", "SHZT" to "9", "SHZTMC" to "已审核",
            "SHJGMC" to "已通过", "SHJG" to "1"))
        for (detail in listOf(mapOf("SHJG" to "other"), mapOf("SHZT" to "", "SHJGMC" to " "))) {
            val merged = row.withDetail(detail)
            assertEquals("已审核·已通过", merged.status)
            assertNotNull(merged.reportUrl)
        }
        assertNull(row.withDetail(mapOf("SHJGMC" to "未通过")).reportUrl)
        assertNull(row.withDetail(mapOf("SHZT" to "8")).reportUrl)
    }

    @Test fun onCampusMultipartMatchesSchoolFields() {
        val spec = parseSpec("""<form><textarea name="qjsy"></textarea>
            <input type="hidden" name="lx" value=""><select required name="qjlb"></select></form>""")
        assertTrue(spec.extras.isEmpty())
        val choice = Choice("QJLX02","事假")
        val draft = Draft(listOf(choice),listOf(Choice("c","地区")),spec).apply {
            type = choice
            contact = "联系人"
            phone = "13800000000"
            start = "2026-12-01 09:00"
            end = "2026-12-01 10:00"
            length = 0 to 1
            reason = "回家"
        }
        val fields = draft.fields()
        assertEquals("Create", fields["operationType"])
        assertEquals("0", fields["lxInd"])
        assertEquals("", fields["lxqx.dm"])
        assertEquals("1", fields["jsHour"])
        assertEquals("1", fields["hour"])
        assertEquals("0", fields["jsTs"])
        assertEquals("0", fields["ts"])
        assertEquals("回家", fields["qjsy"])
        assertFalse(fields.containsKey("qjlx"))
        for (file in listOf(null, "proof.pdf" to "abc".toRequestBody())) {
            val multi = leaveBody(fields,file) as MultipartBody
            val part = multi.parts.single { it.headers!!["Content-Disposition"]!!.contains("name=\"qjlxM.dm\"") }
            val buffer = okio.Buffer()
            part.body.writeTo(buffer)
            assertEquals(choice.id,buffer.readUtf8())
        }
    }

    @Test fun reportDetectionPreservesBytesAndRejectsLoginPages() {
        val pdf = "%PDF-1.7\nexample"
        val body = pdf.toResponseBody()
        assertEquals("pdf", reportFormat(body).first)
        assertEquals(pdf, body.string())
        for (invalid in listOf("", "<html>登录</html>", "{\"result\":false}")) {
            assertTrue(runCatching { reportFormat(invalid.toResponseBody()) }.isFailure)
        }
    }

    @Test fun reportUsesExactRecordId() {
        val id = "18446744073709551614"
        val approved = mapOf("SHZT" to "9", "SHJG" to "1", "SHJGMC" to "已通过")
        val url = LeaveRecord(approved + ("ID" to id)).reportUrl
        assertEquals("https://xgxt.hunau.edu.cn/content/student/leave/stu/apply/myreport?dm=$id", url.toString())
        assertNull(LeaveRecord(emptyMap()).reportUrl)
        val encoded = LeaveRecord(approved + ("ID" to "a&b=2")).reportUrl!!
        assertEquals(1, encoded.querySize)
        assertEquals("a&b=2", encoded.queryParameter("dm"))
    }

    @Test fun formUsesDeclaredNamesAndConstraints() {
        val spec = parseSpec("""<form><textarea name="qjsy"></textarea>
            <input type="hidden" name="code" value="abc">
            <input name="phone" required placeholder="电话">
            <input name="pathFile" type="file" required accept=".pdf"></form>""")
        assertEquals("abc",spec.hidden["code"])
        assertTrue(spec.extras.single().required)
        assertEquals(".pdf",spec.accept)
        assertTrue(spec.fileRequired)
    }

    @Test fun onlyApprovedReportsAreAvailable() {
        for (state in listOf("0", "8", "9", "")) {
            val row = LeaveRecord(mapOf("ID" to "1", "SHZT" to state))
            assertNull(row.reportUrl)
            assertFalse(row.rejected)
        }
        for (label in listOf("未通过","不通过","已驳回")) {
            val row = LeaveRecord(mapOf("ID" to "1","SHZT" to "9","SHJGMC" to label))
            assertTrue(row.rejected)
            assertNull(row.reportUrl)
            assertFalse(row.canCancel)
        }
    }

    @Test fun onlyPendingCanCancel() {
        val waiting = LeaveRecord(mapOf("ID" to "42", "SHZTMC" to "待审核"))
        assertTrue(waiting.canCancel)
        assertTrue(waiting.withDetail(mapOf("SHZT" to " 0 ")).canCancel)
        assertFalse(waiting.withDetail(mapOf("SHZT" to "8")).canCancel)
        fun record(code: String) = LeaveRecord(mapOf("ID" to "1","SHZT" to code,"SHJGMC" to "通过"))
        assertTrue(record("0").canCancel)
        for (code in listOf("8","9","")) assertFalse(record(code).canCancel)
        assertEquals("已审核·通过",record("9").status)
        assertFalse(LeaveRecord(mapOf("SHZT" to "0")).canCancel)
    }

    @Test fun submitEncodings() {
        val fields = mapOf("qjsy" to "事假")
        assertEquals(2, (leaveBody(fields,null) as MultipartBody).size)
        val multi = leaveBody(fields,"proof.pdf" to "abc".toRequestBody()) as MultipartBody
        assertEquals(3,multi.size)
        assertTrue(multi.part(1).headers!!["Content-Disposition"]!!.contains("name=\"pathFile\""))
    }

    @Test fun draftRequiresCompleteTimeAndRegion() {
        val city = Choice("c","城市")
        val province = Choice("p","省",listOf(city))
        val draft = Draft(listOf(Choice("1","事假")),listOf(province),FormSpec())
        with(draft) {
            type = types.single()
            start = "2026-10-01 08:00"
            end = "2026-10-01 10:00"
            reason = "回家"
            contact = "联系人"
            phone = "13800000000"
            leaving = true
            destination = "目的地"
            area = listOf(province)
            assertFalse(valid)
            area = area + city
            assertFalse(valid)
            length = 0 to 2
            for (invalid in listOf("", "123", "12800000000", "1380000000a", "138000000000")) {
                phone = invalid
                assertFalse(valid)
                assertTrue(runCatching { fields() }.isFailure)
            }
            phone = " 13800000000 "
            assertEquals("13800000000", fields()["lxrdh"])
            assertTrue(valid)
            assertEquals("c",fields()["lxqx.dm"])
            assertEquals("回家",fields()["qjsy"])
            end = start
            assertFalse(valid)
        }
    }
}
