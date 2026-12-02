package com.jz.chatshot.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import jxl.Workbook
import jxl.write.Label

class RosterTest {

    private val today: LocalDate = LocalDate.of(2026, 11, 10)

    @Test
    fun parseDate_supportsCommonFormats() {
        val expected = LocalDate.of(2026, 10, 12)
        assertEquals(expected, Roster.parseDate("2026-10-12", today))
        assertEquals(expected, Roster.parseDate("2026/10/12", today))
        assertEquals(expected, Roster.parseDate("2026.10.12", today))
        assertEquals(expected, Roster.parseDate("2026年10月12日", today))
        assertEquals(expected, Roster.parseDate("20261012", today))
        assertEquals(expected, Roster.parseDate(" 2026年10月12日 08:30 ", today))
    }

    @Test
    fun parseDate_supportsMonthDayWithoutYear() {
        assertEquals(LocalDate.of(2026, 10, 12), Roster.parseDate("10月12日", today))
        assertEquals(LocalDate.of(2026, 10, 12), Roster.parseDate("10-12", today))
        assertEquals(LocalDate.of(2026, 10, 12), Roster.parseDate("10/12", today))
        assertEquals(LocalDate.of(2026, 10, 24), Roster.parseDate("10.24", today))
        assertEquals(LocalDate.of(2026, 10, 24), Roster.parseDate("10.24 19:31", today))
        assertEquals(LocalDate.of(2026, 1, 5), Roster.parseDate("1.5", today))
    }

    @Test
    fun parseDate_usesPreviousYearForFarFutureMonthDay() {
        val january = LocalDate.of(2026, 1, 5)
        assertEquals(LocalDate.of(2025, 12, 31), Roster.parseDate("12.31", january))
        assertEquals(LocalDate.of(2026, 1, 5), Roster.parseDate("1.5", january))
    }

    @Test
    fun parseDate_supportsExcelSerial() {
        assertEquals(LocalDate.of(1899, 12, 30).plusDays(45942), Roster.parseDate("45942", today))
        assertEquals(LocalDate.of(1899, 12, 30).plusDays(45942), Roster.parseDate("45942.0", today))
        assertEquals(LocalDate.of(2026, 10, 12), Roster.parseDate("20261012", today))
    }

    @Test
    fun parseDate_rejectsInvalidInput() {
        assertNull(Roster.parseDate("", today))
        assertNull(Roster.parseDate("abc", today))
        assertNull(Roster.parseDate("2026-02-30", today))
        assertNull(Roster.parseDate("99999999", today))
        assertNull(Roster.parseDate("10:30", today))
    }

    @Test
    fun normGrade_normalizesVariants() {
        assertEquals("一年级", Roster.normGrade("1年级"))
        assertEquals("三年级", Roster.normGrade("3"))
        assertEquals("一年级", Roster.normGrade("一（2）班"))
        assertEquals("一年级", Roster.normGrade("一年级2班"))
        assertEquals("一年级", Roster.normGrade("1年级2班"))
        assertEquals("三年级", Roster.normGrade("3班"))
        assertEquals("六年级", Roster.normGrade(" 六 年 级 "))
        assertEquals("初一", Roster.normGrade("初一"))
        assertEquals("高二", Roster.normGrade("高二"))
        assertEquals("七年级", Roster.normGrade("七年级"))
        assertEquals("", Roster.normGrade("  "))
    }

    @Test
    fun xlsxReader_readsSharedStringsMissingCellsAndNumbers() {
        val rows = XlsxReader.read(ByteArrayInputStream(minimalXlsx()))

        assertEquals(4, rows.size)
        assertEquals(listOf("姓名", "年级", "电话"), rows[0])
        // 数字型单元格带不可见标记，供 Roster 判断日期歧义。
        assertEquals(listOf("张小明", "", Sheets.NUMERIC_MARK + "45942"), rows[1])
        assertTrue(rows[2].isEmpty())
        assertEquals(listOf("", "行内"), rows[3])
    }

    @Test
    fun sheets_readRecognizesXlsxBytes() {
        val rows = Sheets.read(ByteArrayInputStream(minimalXlsx()))
        assertEquals(listOf("姓名", "年级", "电话"), rows[0])
        assertEquals(listOf("张小明", "", Sheets.NUMERIC_MARK + "45942"), rows[1])
    }

    @Test
    fun sheets_rejectsNonExcelInput() {
        try {
            Sheets.read(ByteArrayInputStream("not excel".toByteArray()))
            fail("应当抛出 IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertEquals("不是 Excel 文件", e.message)
        }
    }

    @Test
    fun parse_handlesRealTableShapeWithTitleBlankRowsAndFullWidthColon() {
        val rows = listOf(
            listOf("2026年秋季学生沟通记录表"),
            emptyList(),
            listOf(
                "学生姓名", "年级", "与学生关系", "联系电话",
                "沟通时间", "效果或家长建议", "凭证（电话截屏或微聊截屏）"
            ),
            listOf("张小明", "六年级", "妈妈", "000", "10.24 19:31", "", ""),
            emptyList(),
            listOf("王小红", "六年级", "婆婆", "", "10.17 22：00", "", "")
        )

        val result = Roster.parse(rows, today = today)

        assertEquals(2, result.students.size)
        assertTrue(result.issues.isEmpty())
        val first = result.students[0]
        assertEquals("六年级", first.grade)
        assertEquals("张小明", first.name)
        assertEquals("妈妈", first.guardian)
        assertEquals("19:31", first.time)
        assertEquals(LocalDate.of(2026, 10, 24), first.dateFrom)
        assertEquals(LocalDate.of(2026, 10, 24), first.dateTo)
        assertEquals(4, first.sourceRow)
        val second = result.students[1]
        assertEquals("婆婆", second.guardian)
        assertEquals("22:00", second.time)
        assertEquals(LocalDate.of(2026, 10, 17), second.dateFrom)
        assertEquals(6, second.sourceRow)
    }

    @Test
    fun parse_reportsMissingHeader() {
        val result = Roster.parse(listOf(listOf("甲", "乙")))
        assertTrue(result.students.isEmpty())
        assertEquals(1, result.issues.size)
        assertEquals(RosterIssue(0, "未找到表头（需要包含 年级 和 姓名 列）"), result.issues[0])
    }

    @Test
    fun parse_keepsBlankGradeForUngradedExport() {
        val rows = listOf(
            listOf("年级", "姓名", "监护人"),
            listOf("一年级", "", "妈妈"),
            listOf("", "张三", "妈妈"),
            listOf("一年级", "张三", "妈妈")
        )
        val result = Roster.parse(rows, today = today)
        assertEquals(2, result.students.size)
        assertEquals(2, result.issues.size)
        assertEquals("缺少姓名", result.issues[0].message)
        assertEquals(2, result.issues[0].row)
        assertEquals("年级为空，导出时放入未分年级", result.issues[1].message)
        assertEquals(3, result.issues[1].row)
        assertEquals("", result.students[0].grade)
        assertEquals(3, result.students[0].sourceRow)
        assertEquals("一年级", result.students[1].grade)
        assertEquals(4, result.students[1].sourceRow)
    }

    @Test
    fun parse_reportsDuplicatesAndKeepsBothStudents() {
        val rows = listOf(
            listOf("年级", "姓名", "监护人"),
            listOf("一年级", "张三", "妈妈"),
            listOf("一年级", "张三", "妈妈"),
            listOf("一年级", "张三", "爸爸")
        )
        val result = Roster.parse(rows, today = today)
        assertEquals(3, result.students.size)
        assertEquals(1, result.issues.size)
        assertEquals(RosterIssue(3, "与第 2 行重复"), result.issues[0])
        assertEquals(listOf(0, 1, 2), result.students.map { it.id })
    }

    @Test
    fun parse_appliesDeviationToDateRange() {
        val rows = listOf(
            listOf("年级", "姓名", "监护人", "开始日期", "结束日期", "偏差"),
            listOf("一年级", "张三", "妈妈", "2026-10-12", "2026-10-18", "2")
        )
        val result = Roster.parse(rows, today = today)
        assertEquals(1, result.students.size)
        val student = result.students[0]
        assertEquals(LocalDate.of(2026, 10, 10), student.dateFrom)
        assertEquals(LocalDate.of(2026, 10, 20), student.dateTo)
    }

    @Test
    fun parse_supportsSingleCellRangeAndDefaultDates() {
        val rows = listOf(
            listOf("年级", "姓名", "监护人", "沟通时间"),
            listOf("一年级", "李四", "爸爸", "2026-10-12至2026-10-18"),
            listOf("二年级", "王五", "奶奶", "")
        )
        val result = Roster.parse(
            rows,
            defaultFrom = LocalDate.of(2026, 10, 1),
            defaultTo = LocalDate.of(2026, 10, 31),
            today = today
        )
        assertEquals(2, result.students.size)
        assertEquals(LocalDate.of(2026, 10, 12), result.students[0].dateFrom)
        assertEquals(LocalDate.of(2026, 10, 18), result.students[0].dateTo)
        assertEquals(LocalDate.of(2026, 10, 1), result.students[1].dateFrom)
        assertEquals(LocalDate.of(2026, 10, 31), result.students[1].dateTo)
    }

    @Test
    fun parse_invalidDateReportsIssueAndUsesDefaults() {
        val rows = listOf(
            listOf("年级", "姓名", "监护人", "沟通时间"),
            listOf("一年级", "张三", "妈妈", "某天")
        )
        val result = Roster.parse(
            rows,
            defaultFrom = LocalDate.of(2026, 10, 1),
            defaultTo = LocalDate.of(2026, 10, 31),
            today = today
        )
        assertEquals(1, result.issues.size)
        assertEquals(RosterIssue(2, "日期无法识别：某天"), result.issues[0])
        assertEquals(LocalDate.of(2026, 10, 1), result.students[0].dateFrom)
        assertEquals(LocalDate.of(2026, 10, 31), result.students[0].dateTo)
    }

    @Test
    fun parse_doesNotTreatDeviationHeaderContainingTimeAsDateColumn() {
        val rows = listOf(
            listOf("年级", "姓名", "监护人", "时间偏差", "沟通时间"),
            listOf("一年级", "张三", "妈妈", "1", "2026-10-12")
        )
        val result = Roster.parse(rows, today = today)
        assertTrue(result.issues.isEmpty())
        val student = result.students[0]
        assertEquals(LocalDate.of(2026, 10, 11), student.dateFrom)
        assertEquals(LocalDate.of(2026, 10, 13), student.dateTo)
    }

    private val decToday: LocalDate = LocalDate.of(2026, 12, 2)

    private fun parseSingleDateCell(cell: String): RosterResult {
        return Roster.parse(
            listOf(
                listOf("年级", "姓名", "监护人", "沟通时间"),
                listOf("一年级", "张三", "妈妈", cell)
            ),
            today = decToday
        )
    }

    @Test
    fun parse_rosterDateWithSpaceAndHourOnly() {
        val result = parseSingleDateCell("11.30 12")
        assertTrue(result.issues.isEmpty())
        val student = result.students.single()
        assertEquals(LocalDate.of(2026, 11, 30), student.dateFrom)
        assertEquals(LocalDate.of(2026, 11, 30), student.dateTo)
        assertEquals("12:00", student.time)
        assertFalse(student.timeExact)
    }

    @Test
    fun parse_rosterDateWithoutTime() {
        val result = parseSingleDateCell("11.30")
        assertTrue(result.issues.isEmpty())
        val student = result.students.single()
        assertEquals(LocalDate.of(2026, 11, 30), student.dateFrom)
        assertEquals(LocalDate.of(2026, 11, 30), student.dateTo)
    }

    @Test
    fun parse_rosterDecemberFirstHourOnly() {
        val result = parseSingleDateCell("12.1 9")
        assertTrue(result.issues.isEmpty())
        val student = result.students.single()
        assertEquals(LocalDate.of(2026, 12, 1), student.dateFrom)
        assertEquals("09:00", student.time)
    }

    @Test
    fun parse_numericMonthDayCellReportsExcelAmbiguity() {
        val result = Roster.parse(
            Sheets.read(ByteArrayInputStream(numericDateXlsx("11.3"))),
            today = decToday
        )
        val issue = result.issues.single { it.message.contains("可能被 Excel 当成数字") }
        assertEquals(2, issue.row)
        assertEquals(
            "日期可能被 Excel 当成数字：11.3 可能是 11月3日 或 11月30日，请把该列设为文本后重填",
            issue.message
        )
        assertEquals(LocalDate.of(2026, 11, 3), result.students.single().dateFrom)
    }

    @Test
    fun parse_textMonthDayWithOneDecimalHasNoAmbiguityIssue() {
        val result = parseSingleDateCell("11.3")
        assertTrue(result.issues.isEmpty())
        assertEquals(LocalDate.of(2026, 11, 3), result.students.single().dateFrom)
    }

    @Test
    fun parse_numericColumnsDoNotLeakMarkers() {
        val result = Roster.parse(
            Sheets.read(ByteArrayInputStream(numericColumnsXls())),
            today = decToday
        )
        assertTrue(result.issues.isEmpty())
        val student = result.students.single()
        assertEquals("三年级", student.grade)
        assertEquals("张三", student.name)
        assertEquals("妈妈", student.guardian)
        // 数字型偏差 1 正常参与日期计算。
        assertEquals(LocalDate.of(2026, 10, 11), student.dateFrom)
        assertEquals(LocalDate.of(2026, 10, 13), student.dateTo)
        assertFalse(student.grade.contains(Sheets.NUMERIC_MARK))
        assertFalse(student.name.contains(Sheets.NUMERIC_MARK))
        assertFalse(student.guardian.contains(Sheets.NUMERIC_MARK))
        assertFalse(student.time.contains(Sheets.NUMERIC_MARK))
    }

    private fun numericDateXlsx(value: String): ByteArray {
        val sheet = """
            <?xml version="1.0" encoding="UTF-8"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>
                <row r="1">
                  <c r="A1" t="inlineStr"><is><t>年级</t></is></c>
                  <c r="B1" t="inlineStr"><is><t>姓名</t></is></c>
                  <c r="C1" t="inlineStr"><is><t>沟通时间</t></is></c>
                </row>
                <row r="2">
                  <c r="A2" t="inlineStr"><is><t>一年级</t></is></c>
                  <c r="B2" t="inlineStr"><is><t>张三</t></is></c>
                  <c r="C2"><v>$value</v></c>
                </row>
              </sheetData>
            </worksheet>
        """.trimIndent()

        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            zip.write(sheet.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return output.toByteArray()
    }

    private fun numericColumnsXls(): ByteArray {
        val output = ByteArrayOutputStream()
        val workbook = Workbook.createWorkbook(output)
        val sheet = workbook.createSheet("Sheet1", 0)
        sheet.addCell(Label(0, 0, "年级"))
        sheet.addCell(Label(1, 0, "姓名"))
        sheet.addCell(Label(2, 0, "监护人"))
        sheet.addCell(Label(3, 0, "沟通时间"))
        sheet.addCell(Label(4, 0, "偏差"))
        sheet.addCell(jxl.write.Number(0, 1, 3.0))
        sheet.addCell(Label(1, 1, "张三"))
        sheet.addCell(Label(2, 1, "妈妈"))
        sheet.addCell(Label(3, 1, "2026-10-12"))
        sheet.addCell(jxl.write.Number(4, 1, 1.0))
        workbook.write()
        workbook.close()
        return output.toByteArray()
    }

    private fun parseTimeCell(cell: String): RosterResult {
        return Roster.parse(
            listOf(
                listOf("年级", "姓名", "监护人", "沟通时间"),
                listOf("一年级", "张三", "妈妈", cell)
            ),
            today = today
        )
    }

    @Test
    fun parseTime_hourOnlyWithoutMinutes() {
        val a = parseTimeCell("10.25 16").students.single()
        assertEquals("16:00", a.time)
        assertFalse(a.timeExact)

        val b = parseTimeCell("10.25  16").students.single()
        assertEquals("16:00", b.time)
        assertFalse(b.timeExact)
    }

    @Test
    fun parseTime_hourWithDianOrShi() {
        val dian = parseTimeCell("10.25 16点").students.single()
        assertEquals("16:00", dian.time)
        assertFalse(dian.timeExact)

        val shi = parseTimeCell("10.25 16时").students.single()
        assertEquals("16:00", shi.time)
        assertFalse(shi.timeExact)
    }

    @Test
    fun parseTime_hourAndMinutesWithDian() {
        val dian = parseTimeCell("10.25 16点30").students.single()
        assertEquals("16:30", dian.time)
        assertTrue(dian.timeExact)

        val shi = parseTimeCell("10.25 16时30").students.single()
        assertEquals("16:30", shi.time)
        assertTrue(shi.timeExact)
    }

    @Test
    fun parseTime_halfHour() {
        val student = parseTimeCell("10.25 16点半").students.single()
        assertEquals("16:30", student.time)
        assertTrue(student.timeExact)
    }

    @Test
    fun parseTime_colonStillSupported() {
        val halfWidth = parseTimeCell("10.25 19:31").students.single()
        assertEquals("19:31", halfWidth.time)
        assertTrue(halfWidth.timeExact)

        val fullWidth = parseTimeCell("10.25 22：00").students.single()
        assertEquals("22:00", fullWidth.time)
        assertTrue(fullWidth.timeExact)
    }

    @Test
    fun parseTime_invalidTimeIsEmptyWithoutIssue() {
        for (cell in listOf("10.25 24", "10.25 16点60", "10.25 25:00")) {
            val result = parseTimeCell(cell)
            assertTrue("不应产生 issue：$cell", result.issues.isEmpty())
            val student = result.students.single()
            assertEquals("", student.time)
            assertTrue(student.timeExact)
            assertEquals(LocalDate.of(2026, 10, 25), student.dateFrom)
        }
    }

    private fun minimalXlsx(): ByteArray {
        val shared = """
            <?xml version="1.0" encoding="UTF-8"?>
            <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="4" uniqueCount="4">
              <si><t>姓名</t></si>
              <si><t>年级</t></si>
              <si><r><t>张</t></r><r><t>小明</t></r></si>
              <si><t>电话</t><rPh sb="0" eb="1"><t>dianhua</t></rPh></si>
            </sst>
        """.trimIndent()
        val sheet = """
            <?xml version="1.0" encoding="UTF-8"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>
                <row r="1">
                  <c r="A1" t="s"><v>0</v></c>
                  <c r="B1" t="s"><v>1</v></c>
                  <c r="C1" t="s"><v>3</v></c>
                </row>
                <row r="2">
                  <c r="A2" t="s"><v>2</v></c>
                  <c r="C2"><v>45942.0</v></c>
                </row>
                <row r="4">
                  <c r="B4" t="inlineStr"><is><t>行内</t></is></c>
                </row>
              </sheetData>
            </worksheet>
        """.trimIndent()

        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            // 工作表先出现，验证一次遍历不依赖条目顺序。
            zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            zip.write(sheet.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("xl/sharedStrings.xml"))
            zip.write(shared.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return output.toByteArray()
    }
}
