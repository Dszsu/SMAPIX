package io.github.dszsu.smapix

enum class LogSeverity {
    Error,
    Warn,
    Info,
    Debug,
    Trace,
    Other
}

data class ParsedLogLine(
    val text: String,
    val severity: LogSeverity
)

object LogParser {

    fun parseLines(raw: String?): List<ParsedLogLine> {
        if (raw.isNullOrEmpty()) return emptyList()
        val lines = raw.lines()
        val parsed = ArrayList<ParsedLogLine>(lines.size)
        var lastSeverity = LogSeverity.Other

        for (line in lines) {
            val headerSeverity = detectHeaderSeverity(line)
            val resolved = when {
                headerSeverity != LogSeverity.Other -> {
                    lastSeverity = headerSeverity
                    headerSeverity
                }
                line.isBlank() -> {
                    lastSeverity = LogSeverity.Other
                    LogSeverity.Other
                }
                lastSeverity != LogSeverity.Other -> lastSeverity
                else -> LogSeverity.Other
            }
            parsed.add(ParsedLogLine(line, resolved))
        }
        return parsed
    }

    private fun detectHeaderSeverity(line: String): LogSeverity {
        if (line.isBlank()) return LogSeverity.Other
        val head = if (line.length > 32) line.substring(0, 32) else line
        // SMAPI lines: "[HH:mm:ss ERROR SMAPI]", "[HH:mm:ss WARN ...]", etc.
        // Bootstrap lines: "[HH:mm:ss.fff INF]", "[HH:mm:ss.fff WRN]", "[HH:mm:ss.fff ERR]"
        return when {
            head.contains(" ERROR ") || head.contains(" ALERT ") || head.contains(" ERR]") -> LogSeverity.Error
            head.contains(" WARN ") || head.contains(" WRN]") -> LogSeverity.Warn
            head.contains(" INFO ") || head.contains(" INF]") -> LogSeverity.Info
            head.contains(" TRACE ") -> LogSeverity.Trace
            head.contains(" DEBUG ") -> LogSeverity.Debug
            else -> LogSeverity.Other
        }
    }
}
