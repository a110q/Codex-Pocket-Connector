package dev.codexpocket.app

import org.junit.Assert.*
import org.junit.Test

class DocumentTypesTest {
    @Test fun documentsUseSpecificViewerTypesButProgramsHaveNoOpenAction(){
        assertEquals("application/pdf",viewerType("讲义.第四版.PDF"))
        assertEquals("application/vnd.openxmlformats-officedocument.wordprocessingml.document",viewerType("练习.docx"))
        assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",viewerType("成绩.XLSX"))
        assertEquals("application/vnd.openxmlformats-officedocument.presentationml.presentation",viewerType("总结.pptx"))
        assertEquals("application/msword",viewerType("总结.doc"))
        assertEquals("application/vnd.ms-excel",viewerType("统计.xls"))
        assertEquals("application/vnd.ms-powerpoint",viewerType("季度.ppt"))
        assertEquals("docx",officeExtension("中文 文件.DOCX"))
        assertEquals("xlsx",officeExtension("工作簿.xlsx"))
        assertEquals("pptx",officeExtension("文稿.pPtX"))
        for(name in listOf("讲义.doc","表格.xls","演示.ppt","财务.ods","通告.wps","导出.et","演示.dps")){
            assertNotNull(viewerType(name))
            assertNull(officeExtension(name))
        }
        for(name in listOf("app.apk","setup.exe","run.sh","path.pdf.apk","未知文件","UNKNOWN.abc"))assertNull(viewerType(name))
    }
}
