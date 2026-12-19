package app.aaps.implementation.logging

import app.aaps.core.interfaces.logging.LogLevel
import app.aaps.core.interfaces.logging.LoggerUtils
import app.aaps.core.keys.IntNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.implementation.maintenance.DesktopFolders

/**
 * The desktop answer to [LoggerUtils].
 *
 * Same shape as `LoggerUtilsIos`: `AAPSLoggerDesktop` has no logback behind it, so this only
 * persists the level the maintenance screen shows and changes. The log directory is the folder the
 * desktop logger writes into, beside the database.
 */
class LoggerUtilsDesktop(private val preferences: Preferences) : LoggerUtils {

    override var suffix = ".log"

    override val logDirectory: String
        get() = DesktopFolders.log.parent ?: ""

    override fun initializeLogLevel() = Unit

    override fun logLevel(): LogLevel = LogLevel.fromStored(preferences.get(IntNonKey.LogLevel))

    override fun setLogLevel(level: LogLevel) {
        preferences.put(IntNonKey.LogLevel, level.ordinal)
    }
}
