package io.github.rsgarrido.sazanami.player

import androidx.media3.common.Player

enum class RepeatMode {
    OFF,
    ALL,
    ONE;

    internal fun next(): RepeatMode = when (this) {
        OFF -> ALL
        ALL -> ONE
        ONE -> OFF
    }

    internal fun toMedia3(): Int = when (this) {
        OFF -> Player.REPEAT_MODE_OFF
        ALL -> Player.REPEAT_MODE_ALL
        ONE -> Player.REPEAT_MODE_ONE
    }

    companion object {
        internal fun fromMedia3(value: Int): RepeatMode = when (value) {
            Player.REPEAT_MODE_ALL -> ALL
            Player.REPEAT_MODE_ONE -> ONE
            else -> OFF
        }
    }
}