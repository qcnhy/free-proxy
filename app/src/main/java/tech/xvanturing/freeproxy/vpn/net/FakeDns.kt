package tech.xvanturing.freeproxy.vpn.net

/** Process-wide mapping: cached addresses remain valid across VPN reconnects. */
internal object FakeDns {
    const val DNS_ADDRESS = "198.18.0.1"
    private const val BASE = 0xc6120000.toInt()
    const val DNS_IPV4 = BASE + 1
    private const val SIZE = 1 shl 17
    private val byName = HashMap<String, Int>()
    private val byAddress = HashMap<Int, String>()
    // Never reassign a live process's addresses. Randomize the starting point across restarts.
    private val start = kotlin.random.Random.nextInt(SIZE - 2)

    fun isFake(address: Int): Boolean = (address and -SIZE) == BASE

    @Synchronized fun lookup(address: Int): String? = byAddress[address]

    @Synchronized private fun allocate(name: String): Int? {
        byName[name]?.let { return it }
        if (byName.size >= SIZE - 2) return null
        val address = BASE + 2 + (start + byName.size) % (SIZE - 2)
        byAddress[address] = name
        byName[name] = address
        return address
    }

    fun answer(query: ByteArray): ByteArray? {
        if (query.size < 12 || query.u16(4) != 1 || (query.u16(2) and 0xf800) != 0) return null
        val question = DnsMessage.readQuestion(query, 0, query.size) ?: return null
        val end = DnsMessage.questionEnd(query, 0, query.size) ?: return null
        if (query.u16(end - 2) != 1) return null
        val name = question.name.lowercase()
        if (!isValidProxyName(name)) return null
        val address = if (question.type == DnsQuestion.TYPE_A) allocate(name) ?: return null else 0
        val ip = (24 downTo 0 step 8).joinToString(".") { ((address ushr it) and 255).toString() }
        return DnsResponse.buildBlockedResponse(query, query.size, ip)
    }

    fun isValidProxyName(name: String): Boolean = name.length in 1..253 && name.split('.').all { label ->
        label.length in 1..63 && label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }
    }
}
