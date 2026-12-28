package radio.ui

import kotlin.js.Date

fun clock(millis: Long): String = Date(millis.toDouble()).let { "${two(it.getHours())}:${two(it.getMinutes())}" }

fun day(millis: Long): String {
    val date = Date(millis.toDouble())
    val weekday = "일월화수목금토"[date.getDay()]
    val year = if (date.getFullYear() == Date().getFullYear()) "" else "${date.getFullYear()}년 "
    return "$year${date.getMonth() + 1}월 ${date.getDate()}일 $weekday"
}

fun length(millis: Long): String = (millis / 1000).let { "${it / 60}:${two((it % 60).toInt())}" }

/** Local midnight of a `yyyy-MM-dd` value and of the day after it. */
fun dayRange(value: String): Pair<Long, Long>? {
    val (year, month, date) = value.split("-").mapNotNull { it.toIntOrNull() }.takeIf { it.size == 3 } ?: return null
    return Date(year, month - 1, date).getTime().toLong() to Date(year, month - 1, date + 1).getTime().toLong()
}

private fun two(number: Int) = number.toString().padStart(2, '0')
