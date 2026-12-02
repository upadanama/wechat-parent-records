package com.jz.chatshot.core

import java.io.BufferedInputStream
import java.io.InputStream

/** 根据文件头自动选择 .xls / .xlsx 读取器。 */
object Sheets {

    /**
     * 数字型单元格的前缀标记：Excel 会把 "11.30" 存成数字 11.3，
     * 读取器用这个不可见前缀标记“这格是数字”，供日期解析提示歧义。
     */
    const val NUMERIC_MARK = "\u0000N"

    /** 去掉数字型单元格标记，普通取值前都要调用。 */
    fun withoutNumericMark(text: String): String =
        if (text.startsWith(NUMERIC_MARK)) text.substring(NUMERIC_MARK.length) else text

    fun read(input: InputStream): List<List<String>> {
        val buffered = BufferedInputStream(input)
        buffered.mark(8)
        val head = ByteArray(4)
        var count = 0
        while (count < head.size) {
            val n = buffered.read(head, count, head.size - count)
            if (n <= 0) break
            count += n
        }
        buffered.reset()

        val b0 = if (count > 0) head[0].toInt() and 0xFF else -1
        val b1 = if (count > 1) head[1].toInt() and 0xFF else -1
        val b2 = if (count > 2) head[2].toInt() and 0xFF else -1
        val b3 = if (count > 3) head[3].toInt() and 0xFF else -1

        return when {
            b0 == 0xD0 && b1 == 0xCF && b2 == 0x11 && b3 == 0xE0 -> XlsReader.read(buffered)
            b0 == 0x50 && b1 == 0x4B -> XlsxReader.read(buffered)
            else -> throw IllegalArgumentException("不是 Excel 文件")
        }
    }
}
