package com.jz.chatshot.core

import java.time.LocalDate
import java.util.Locale

object Roster {

    private val GUARDIAN_KEYS = listOf("监护人", "称呼", "沟通对象", "家长", "关系")
    private val DATE_KEYS = listOf("日期", "时间")
    private val COLON_TIME = Regex("""^(\d{1,2}):(\d{2})$""")
    private val HOUR_ONLY = Regex("""^(\d{1,2})$""")
    private val CN_TIME = Regex("""^(\d{1,2})[点时](?:(\d{1,2})分?)?$""")
    private val CN_HALF = Regex("""^(\d{1,2})[点时]半$""")
    private val FULL_DATE = Regex("""^(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})$""")
    private val CN_DATE = Regex("""^(\d{4})年(\d{1,2})月(\d{1,2})[日号]?$""")
    private val COMPACT_DATE = Regex("""^(\d{8})$""")
    private val NUMBER = Regex("""^(\d+)(?:\.0+)?$""")
    private val AMBIGUOUS_NUMERIC_DATE = Regex("""^(\d{1,2})\.(\d)$""")
    private val CN_MONTH_DAY = Regex("""^(\d{1,2})月(\d{1,2})[日号]?$""")
    private val SHORT_MONTH_DAY = Regex("""^(\d{1,2})[-/.](\d{1,2})$""")
    private val CHINESE_DIGITS = "一二三四五六七八九"
    private val DIGIT_TO_CHINESE = mapOf(
        '1' to '一', '2' to '二', '3' to '三', '4' to '四', '5' to '五',
        '6' to '六', '7' to '七', '8' to '八', '9' to '九'
    )
    private val RANGE_SEPARATORS = listOf("~", "至", "到")

    private data class Columns(
        val grade: Int,
        val name: Int,
        val guardian: Int,
        val dateFrom: Int,
        val dateTo: Int,
        val date: Int,
        val deviation: Int
    )

    private data class TimeParts(val dateText: String, val time: String, val exact: Boolean)
    private data class ParsedTime(val value: String, val exact: Boolean)

    fun parse(
        rows: List<List<String>>,
        defaultFrom: LocalDate? = null,
        defaultTo: LocalDate? = null,
        today: LocalDate = LocalDate.now()
    ): RosterResult {
        val issues = ArrayList<RosterIssue>()
        val header = findHeader(rows)
            ?: return RosterResult(
                emptyList(),
                listOf(RosterIssue(0, "未找到表头（需要包含 年级 和 姓名 列）"))
            )
        val (headerIndex, cols) = header
        val students = ArrayList<Student>()
        val firstRows = HashMap<String, Int>()

        for (r in headerIndex + 1 until rows.size) {
            val row = rows[r]
            val gradeRaw = cell(row, cols.grade)
            val nameRaw = cell(row, cols.name)
            if (gradeRaw.isBlank() && nameRaw.isBlank()) continue
            if (nameRaw.isBlank()) {
                issues.add(RosterIssue(r + 1, "缺少姓名"))
                continue
            }
            if (gradeRaw.isBlank()) {
                issues.add(RosterIssue(r + 1, "年级为空，导出时放入未分年级"))
            }

            val grade = normGrade(gradeRaw)
            val name = nameRaw.trim()
            val guardian = cell(row, cols.guardian)
            var time = ""
            var timeExact = true
            var from: LocalDate? = null
            var to: LocalDate? = null
            var dateInvalid = false

            if (cols.dateFrom >= 0 && cols.dateTo >= 0) {
                val rawFrom = cell(row, cols.dateFrom)
                val rawTo = cell(row, cols.dateTo)
                if (isNumericCell(row, cols.dateFrom)) {
                    warnAmbiguousNumericDate(issues, r + 1, rawFrom, today)
                }
                if (isNumericCell(row, cols.dateTo)) {
                    warnAmbiguousNumericDate(issues, r + 1, rawTo, today)
                }
                val fromParts = splitTime(rawFrom)
                val toParts = splitTime(rawTo)
                val fromText = fromParts.dateText
                val toText = toParts.dateText
                time = fromParts.time.ifEmpty { toParts.time }
                timeExact = if (fromParts.time.isNotEmpty()) fromParts.exact else toParts.exact

                var parsedFrom: LocalDate? = null
                var parsedTo: LocalDate? = null
                if (fromText.isNotBlank()) {
                    parsedFrom = parseDate(fromText, today)
                    if (parsedFrom == null) {
                        issues.add(RosterIssue(r + 1, "日期无法识别：$rawFrom"))
                        dateInvalid = true
                    }
                }
                if (toText.isNotBlank()) {
                    parsedTo = parseDate(toText, today)
                    if (parsedTo == null) {
                        issues.add(RosterIssue(r + 1, "日期无法识别：$rawTo"))
                        dateInvalid = true
                    }
                }
                if (!dateInvalid && (parsedFrom != null || parsedTo != null)) {
                    from = parsedFrom ?: parsedTo
                    to = parsedTo ?: parsedFrom
                }
            } else if (cols.date >= 0) {
                val raw = cell(row, cols.date)
                if (isNumericCell(row, cols.date)) {
                    warnAmbiguousNumericDate(issues, r + 1, raw, today)
                }
                if (raw.isNotBlank()) {
                    val parts = splitTime(raw)
                    time = parts.time
                    timeExact = parts.exact
                    val bounds = if (parts.dateText.isBlank()) null else parseDateCell(parts.dateText, today)
                    if (parts.dateText.isNotBlank() && bounds == null) {
                        issues.add(RosterIssue(r + 1, "日期无法识别：$raw"))
                        dateInvalid = true
                    } else if (bounds != null) {
                        from = bounds.first
                        to = bounds.second
                    }
                }
            }

            var deviation = 0
            if (cols.deviation >= 0) {
                val devText = cell(row, cols.deviation)
                if (devText.isNotEmpty()) {
                    deviation = devText.toIntOrNull() ?: run {
                        issues.add(RosterIssue(r + 1, "偏差无法识别：$devText"))
                        0
                    }
                }
            }

            if (!dateInvalid && from != null && to != null) {
                from = from.minusDays(deviation.toLong())
                to = to.plusDays(deviation.toLong())
                if (from.isAfter(to)) {
                    val tmp = from
                    from = to
                    to = tmp
                }
            } else {
                from = defaultFrom
                to = defaultTo
                if (from == null && to != null) from = to
                if (to == null && from != null) to = from
            }

            val key = "$grade|$name|$guardian"
            val firstRow = firstRows[key]
            if (firstRow != null) {
                issues.add(RosterIssue(r + 1, "与第 $firstRow 行重复"))
            } else {
                firstRows[key] = r + 1
            }

            students.add(
                Student(
                    id = students.size,
                    grade = grade,
                    name = name,
                    guardian = guardian,
                    dateFrom = from,
                    dateTo = to,
                    time = time,
                    timeExact = timeExact,
                    sourceRow = r + 1
                )
            )
        }
        return RosterResult(students, issues)
    }

    fun parseDate(s: String, today: LocalDate = LocalDate.now()): LocalDate? {
        val normalized = s.trim().replace('：', ':').replace('　', ' ')
        if (normalized.isEmpty()) return null
        val text = removeTimeTokens(normalized)
        if (text.isEmpty()) return null

        CN_DATE.matchEntire(text)?.let { m ->
            return safeDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        }
        FULL_DATE.matchEntire(text)?.let { m ->
            return safeDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        }
        COMPACT_DATE.matchEntire(text)?.let { m ->
            val digits = m.groupValues[1]
            return safeDate(digits.substring(0, 4).toInt(), digits.substring(4, 6).toInt(), digits.substring(6, 8).toInt())
        }
        NUMBER.matchEntire(text)?.let { m ->
            val value = m.groupValues[1].toIntOrNull() ?: return null
            if (value in 20000..80000) {
                return LocalDate.of(1899, 12, 30).plusDays(value.toLong())
            }
        }
        CN_MONTH_DAY.matchEntire(text)?.let { m ->
            return monthDay(m.groupValues[1].toInt(), m.groupValues[2].toInt(), today)
        }
        SHORT_MONTH_DAY.matchEntire(text)?.let { m ->
            return monthDay(m.groupValues[1].toInt(), m.groupValues[2].toInt(), today)
        }
        return null
    }

    fun normGrade(s: String): String {
        val t = s.filterNot { it.isWhitespace() }
        if (t.isEmpty()) return ""
        for (g in listOf("初一", "初二", "初三", "高一", "高二", "高三")) {
            if (t.startsWith(g)) return g
        }
        val first = t[0]
        if (t.length >= 3 && first in CHINESE_DIGITS && t.startsWith("${first}年级")) {
            return "${first}年级"
        }
        if (t.length >= 3 && first in '1'..'9' && t.startsWith("${first}年级")) {
            return "${DIGIT_TO_CHINESE[first]}年级"
        }
        if (t.length >= 2 && first in CHINESE_DIGITS &&
            (t[1] == '（' || t[1] == '(' || t[1] == '班' || t[1].isDigit())
        ) {
            return "${first}年级"
        }
        if (t.length >= 2 && first in '1'..'9' &&
            (t[1] == '（' || t[1] == '(' || t[1] == '班')
        ) {
            return "${DIGIT_TO_CHINESE[first]}年级"
        }
        if (t.length == 1) {
            if (first in '1'..'9') return "${DIGIT_TO_CHINESE[first]}年级"
            if (first in CHINESE_DIGITS) return "${first}年级"
        }
        return t
    }

    private fun findHeader(rows: List<List<String>>): Pair<Int, Columns>? {
        val limit = minOf(10, rows.size)
        for (i in 0 until limit) {
            val row = rows[i]
            val name = row.indexOfFirst { it.contains("姓名") }.takeIf { it >= 0 }
                ?: row.indexOfFirst { it.contains("学生") }.takeIf { it >= 0 }
                ?: continue
            val grade = row.indexOfFirst { it.contains("年级") }
            if (grade < 0 || grade == name) continue

            val guardian = row.indices.firstOrNull { idx ->
                idx != grade && idx != name && GUARDIAN_KEYS.any { row[idx].contains(it) }
            } ?: -1
            val deviation = row.indices.firstOrNull { idx ->
                idx != grade && idx != name && idx != guardian && row[idx].contains("偏差")
            } ?: -1
            val dateCols = row.indices.filter { idx ->
                idx != grade && idx != name && idx != guardian && idx != deviation &&
                    DATE_KEYS.any { row[idx].contains(it) }
            }
            val start = dateCols.firstOrNull { idx ->
                row[idx].contains("开始") || row[idx].contains("起")
            }
            val end = dateCols.firstOrNull { idx ->
                row[idx].contains("结束") || row[idx].contains("止")
            }
            var dateFrom = -1
            var dateTo = -1
            var date = -1
            if (start != null && end != null && start != end) {
                dateFrom = start
                dateTo = end
            } else {
                date = dateCols.firstOrNull() ?: -1
            }
            return i to Columns(
                grade = grade,
                name = name,
                guardian = guardian,
                dateFrom = dateFrom,
                dateTo = dateTo,
                date = date,
                deviation = deviation
            )
        }
        return null
    }

    private fun parseDateCell(text: String, today: LocalDate): Pair<LocalDate, LocalDate>? {
        if (text.isBlank()) return null
        for (separator in RANGE_SEPARATORS) {
            val index = text.indexOf(separator)
            if (index > 0) {
                val left = text.substring(0, index).trim()
                val right = text.substring(index + separator.length).trim()
                if (left.isNotEmpty() && right.isNotEmpty()) {
                    val from = parseDate(left, today) ?: return null
                    val to = parseDate(right, today) ?: return null
                    return from to to
                }
            }
        }
        val date = parseDate(text, today) ?: return null
        return date to date
    }

    private fun splitTime(raw: String): TimeParts {
        val normalized = raw.trim().replace('：', ':').replace('　', ' ')
        if (normalized.isEmpty()) return TimeParts("", "", true)
        val kept = ArrayList<String>()
        var time = ""
        var exact = true
        for (token in normalized.split(Regex("""\s+"""))) {
            if (token.isEmpty()) continue
            val parsed = parseTimeToken(token)
            if (parsed != null) {
                if (time.isEmpty() && parsed.value.isNotEmpty()) {
                    time = parsed.value
                    exact = parsed.exact
                }
            } else {
                kept.add(token)
            }
        }
        return TimeParts(kept.joinToString(" "), time, exact)
    }

    private fun parseTimeToken(token: String): ParsedTime? {
        COLON_TIME.matchEntire(token)?.let { match ->
            val hour = match.groupValues[1].toInt()
            val minute = match.groupValues[2].toInt()
            if (hour !in 0..23 || minute !in 0..59) return ParsedTime("", true)
            return ParsedTime(hhmm(hour, minute), true)
        }
        CN_HALF.matchEntire(token)?.let { match ->
            val hour = match.groupValues[1].toInt()
            if (hour !in 0..23) return ParsedTime("", true)
            return ParsedTime(hhmm(hour, 30), true)
        }
        CN_TIME.matchEntire(token)?.let { match ->
            val hour = match.groupValues[1].toInt()
            val minuteText = match.groupValues[2]
            val minute = minuteText.toIntOrNull() ?: 0
            if (hour !in 0..23 || (minuteText.isNotEmpty() && minute !in 0..59)) {
                return ParsedTime("", true)
            }
            return ParsedTime(hhmm(hour, minute), minuteText.isNotEmpty())
        }
        HOUR_ONLY.matchEntire(token)?.let { match ->
            val hour = match.groupValues[1].toInt()
            if (hour !in 0..23) return ParsedTime("", true)
            return ParsedTime(hhmm(hour, 0), false)
        }
        return null
    }

    private fun hhmm(hour: Int, minute: Int): String =
        String.format(Locale.ROOT, "%02d:%02d", hour, minute)

    private fun removeTimeTokens(text: String): String {
        val kept = text.split(Regex("""\s+""")).filter { it.isNotEmpty() && parseTimeToken(it) == null }
        return kept.joinToString(" ")
    }

    private fun monthDay(month: Int, day: Int, today: LocalDate): LocalDate? {
        val date = safeDate(today.year, month, day) ?: return null
        return if (date.isAfter(today.plusDays(30))) date.minusYears(1) else date
    }

    private fun safeDate(year: Int, month: Int, day: Int): LocalDate? =
        runCatching { LocalDate.of(year, month, day) }.getOrNull()

    /** 数字型单元格里的 11.3 可能是 11月3日，也可能是被 Excel 吃掉 0 的 11月30日。 */
    private fun warnAmbiguousNumericDate(
        issues: MutableList<RosterIssue>,
        rowNumber: Int,
        raw: String,
        today: LocalDate
    ) {
        val match = AMBIGUOUS_NUMERIC_DATE.matchEntire(raw) ?: return
        val month = match.groupValues[1].toInt()
        val day = match.groupValues[2].toInt()
        if (safeDate(today.year, month, day) == null) return
        val meanings = ArrayList<String>()
        meanings.add("${month}月${day}日")
        val doubledDay = day * 10
        if (safeDate(today.year, month, doubledDay) != null) {
            meanings.add("${month}月${doubledDay}日")
        }
        issues.add(
            RosterIssue(
                rowNumber,
                "日期可能被 Excel 当成数字：$raw 可能是 ${meanings.joinToString(" 或 ")}，请把该列设为文本后重填"
            )
        )
    }

    private fun isNumericCell(row: List<String>, index: Int): Boolean =
        index >= 0 && index < row.size && row[index].trim().startsWith(Sheets.NUMERIC_MARK)

    private fun cell(row: List<String>, index: Int): String =
        if (index >= 0 && index < row.size) {
            Sheets.withoutNumericMark(row[index].trim())
        } else {
            ""
        }
}
