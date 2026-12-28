package com.beamlink.protocol.util

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** Seasons of the Christian church year. The rest of the year uses the everyday BeamLink icon. */
enum class Season {
    Advent,
    Christmas,
    Epiphany,
    Lent,
    HolyWeek,
    Easter,
    Pentecost
}

object ChurchYear {
    /** Western Easter Sunday (Meeus/Jones/Butcher). */
    fun easter(year: Int): LocalDate {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val d = b / 4
        val e = b % 4
        val f = (b + 8) / 25
        val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4
        val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val n = h + l - 7 * m + 114
        return LocalDate.of(year, n / 31, n % 31 + 1)
    }

    /** Fourth Sunday before Christmas Day. */
    fun advent(year: Int): LocalDate =
        LocalDate.of(year, 12, 25)
            .with(TemporalAdjusters.previous(DayOfWeek.SUNDAY))
            .minusWeeks(3)

    /** Matches Word-Duel-Android's exact church-year calendar. */
    fun seasonOn(day: LocalDate = LocalDate.now()): Season? {
        val fromEaster = day.toEpochDay() - easter(day.year).toEpochDay()
        return when {
            (day.monthValue == 12 && day.dayOfMonth >= 15) ||
                (day.monthValue == 1 && day.dayOfMonth <= 5) -> Season.Christmas
            day >= advent(day.year) -> Season.Advent
            day.monthValue == 1 && day.dayOfMonth <= 12 -> Season.Epiphany
            fromEaster in -46..-8 -> Season.Lent
            fromEaster in -7..-1 -> Season.HolyWeek
            fromEaster in 0..48 -> Season.Easter
            fromEaster in 49..55 -> Season.Pentecost
            else -> null
        }
    }
}

