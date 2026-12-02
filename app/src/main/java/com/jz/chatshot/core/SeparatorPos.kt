package com.jz.chatshot.core

import kotlin.math.abs

/**
 * 微信聊天页时间分隔的位置特征：水平居中、宽度窄。
 * 消息气泡贴左或贴右，正文即使长得像时间也不应算作分隔。
 */
object SeparatorPos {

    fun isCentered(left: Int, right: Int, screenWidth: Int): Boolean {
        if (screenWidth <= 0) return true
        val width = right - left
        if (width <= 0 || width > screenWidth * 0.6) return false
        val center = (left + right) / 2.0
        return abs(center - screenWidth / 2.0) <= screenWidth * 0.12
    }
}
