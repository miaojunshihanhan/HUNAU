package com.campusbox.hunau.feature.repair

import org.junit.Assert.*
import org.junit.Test

class RepairLogTest {
    @Test fun attachmentReferencesPreserveText() {
        val log = "上传附件$$\"图片.png\"$$<<rpc?method=/v2/file/download&id=file-1>>，已处理"
        assertEquals("file-1",fileLink.find(log)?.groupValues?.get(1))
        assertEquals("上传附件\"图片.png\"，已处理",cleanLog(log))
        assertEquals("转派到维修组", cleanLog("转派到维修组"))
    }
}
