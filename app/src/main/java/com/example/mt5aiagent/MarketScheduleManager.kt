package com.example.mt5aiagent

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

object MarketScheduleManager {
    data class Config(
        val enabled: Boolean = true,
        val timezone: String = "Asia/Jakarta",
        val openDayOfWeek: Int = Calendar.MONDAY,
        val openHour: Int = 5,
        val closeDayOfWeek: Int = Calendar.SATURDAY,
        val closeHour: Int = 4,
        val preCloseHours: Int = 3,
        val hardCloseMinutes: Int = 30
    )

    enum class State {
        OPEN,
        PRE_CLOSE,
        HARD_CLOSE,
        SLEEPING
    }

    fun getState(config: Config = Config()): State {
        if (!config.enabled) return State.OPEN
        if (isMarketClosed(config)) return State.SLEEPING
        val timeUntilClose = getTimeUntilCloseMs(config)
        val preCloseMs = config.preCloseHours * 60L * 60L * 1000L
        val hardCloseMs = config.hardCloseMinutes * 60L * 1000L
        return when {
            timeUntilClose <= hardCloseMs -> State.HARD_CLOSE
            timeUntilClose <= preCloseMs -> State.PRE_CLOSE
            else -> State.OPEN
        }
    }

    fun isHardCloseTime(config: Config = Config()): Boolean =
        getTimeUntilCloseMs(config) <= config.hardCloseMinutes * 60L * 1000L

    fun isMarketClosed(config: Config = Config()): Boolean {
        val cal = Calendar.getInstance(TimeZone.getTimeZone(config.timezone))
        val day = cal.get(Calendar.DAY_OF_WEEK)
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        return when {
            day == Calendar.SATURDAY && hour >= config.closeHour -> true
            day == Calendar.SUNDAY -> true
            day == Calendar.MONDAY && hour < config.openHour -> true
            else -> false
        }
    }

    fun getTimeUntilCloseMs(config: Config = Config()): Long {
        val now = System.currentTimeMillis()
        val closeCal = Calendar.getInstance(TimeZone.getTimeZone(config.timezone))
        closeCal.set(Calendar.DAY_OF_WEEK, config.closeDayOfWeek)
        closeCal.set(Calendar.HOUR_OF_DAY, config.closeHour)
        closeCal.set(Calendar.MINUTE, 0)
        closeCal.set(Calendar.SECOND, 0)
        closeCal.set(Calendar.MILLISECOND, 0)
        if (closeCal.timeInMillis <= now) closeCal.add(Calendar.DAY_OF_YEAR, 7)
        return closeCal.timeInMillis - now
    }

    fun getTimeUntilCloseFormatted(config: Config = Config()): String =
        formatMs(getTimeUntilCloseMs(config))

    fun getTimeUntilOpenMs(config: Config = Config()): Long {
        val now = System.currentTimeMillis()
        val openCal = Calendar.getInstance(TimeZone.getTimeZone(config.timezone))
        openCal.set(Calendar.DAY_OF_WEEK, config.openDayOfWeek)
        openCal.set(Calendar.HOUR_OF_DAY, config.openHour)
        openCal.set(Calendar.MINUTE, 0)
        openCal.set(Calendar.SECOND, 0)
        openCal.set(Calendar.MILLISECOND, 0)
        if (openCal.timeInMillis <= now) openCal.add(Calendar.DAY_OF_YEAR, 7)
        return openCal.timeInMillis - now
    }

    fun getTimeUntilOpenFormatted(config: Config = Config()): String =
        formatMs(getTimeUntilOpenMs(config))

    fun getTimeUntilHardCloseFormatted(config: Config = Config()): String =
        formatMs((getTimeUntilCloseMs(config) - config.hardCloseMinutes * 60L * 1000L).coerceAtLeast(0L))

    fun getScheduleInfo(config: Config = Config()): String {
        val closeDay = dayName(config.closeDayOfWeek)
        val openDay = dayName(config.openDayOfWeek)
        return buildString {
            appendLine("Buka: $openDay ${String.format(Locale.US, "%02d:00", config.openHour)} WIB")
            appendLine("Tutup: $closeDay ${String.format(Locale.US, "%02d:00", config.closeHour)} WIB")
            appendLine("Pre-close: ${config.preCloseHours} jam sebelum tutup")
            appendLine("Hard close: ${config.hardCloseMinutes} menit sebelum tutup")
            appendLine("Timezone: ${config.timezone}")
        }.trim()
    }

    fun stateIcon(state: State): String = when (state) {
        State.OPEN -> "🟢"
        State.PRE_CLOSE -> "🌙"
        State.HARD_CLOSE -> "🚨"
        State.SLEEPING -> "😴"
    }

    fun stateLabel(state: State): String = when (state) {
        State.OPEN -> "OPEN"
        State.PRE_CLOSE -> "PRE-CLOSE"
        State.HARD_CLOSE -> "HARD CLOSE"
        State.SLEEPING -> "SLEEPING"
    }

    private fun formatMs(ms: Long): String {
        val d = ms / (24 * 60 * 60 * 1000L)
        val h = (ms % (24 * 60 * 60 * 1000L)) / (60 * 60 * 1000L)
        val m = (ms % (60 * 60 * 1000L)) / (60 * 1000L)
        return when {
            d > 0 -> "${d}d ${h}h ${m}m"
            h > 0 -> "${h}h ${m}m"
            else -> "${m}m"
        }
    }

    private fun dayName(day: Int): String = when (day) {
        Calendar.SUNDAY -> "Minggu"
        Calendar.MONDAY -> "Senin"
        Calendar.TUESDAY -> "Selasa"
        Calendar.WEDNESDAY -> "Rabu"
        Calendar.THURSDAY -> "Kamis"
        Calendar.FRIDAY -> "Jumat"
        Calendar.SATURDAY -> "Sabtu"
        else -> "?"
    }
}
