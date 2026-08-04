package tech.xvanturing.freeproxy.vpn.log

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class LogKind {
    SERVICE,
    DNS,
    CONNECT,
}

/** 决定日志行的底色，与参考实现保持一致的语义。 */
enum class LogLevel {
    NEUTRAL,
    SUCCESS,
    NOTICE,
    FAILURE,
}

data class LogEntry(
    val id: Long,
    val timestampMillis: Long,
    val kind: LogKind,
    val title: String,
    val status: String? = null,
    val packageName: String? = null,
    val level: LogLevel = LogLevel.NEUTRAL,
)

/**
 * 隧道活动日志。
 *
 * 定量环形缓冲，写满即丢最旧的一条 —— 日志只用于观察当下发生了什么，
 * 不需要也不应该无限增长。
 */
object TunnelLog {

    private const val CAPACITY = 600

    private val lock = Any()
    private val buffer = ArrayDeque<LogEntry>()
    private var nextId = 1L

    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    fun service(title: String, level: LogLevel = LogLevel.NOTICE) {
        append(LogKind.SERVICE, title, null, null, level)
    }

    fun dns(query: String, packageName: String?) {
        append(LogKind.DNS, query, null, packageName, LogLevel.NEUTRAL)
    }

    fun connect(target: String, packageName: String?, status: String?, level: LogLevel) {
        append(LogKind.CONNECT, target, status, packageName, level)
    }

    fun clear() {
        synchronized(lock) { buffer.clear() }
        _entries.value = emptyList()
    }

    private fun append(
        kind: LogKind,
        title: String,
        status: String?,
        packageName: String?,
        level: LogLevel,
    ) {
        val snapshot = synchronized(lock) {
            buffer.addLast(
                LogEntry(
                    id = nextId++,
                    timestampMillis = System.currentTimeMillis(),
                    kind = kind,
                    title = title,
                    status = status,
                    packageName = packageName,
                    level = level,
                ),
            )
            while (buffer.size > CAPACITY) buffer.removeFirst()
            buffer.toList()
        }
        _entries.value = snapshot
    }
}
