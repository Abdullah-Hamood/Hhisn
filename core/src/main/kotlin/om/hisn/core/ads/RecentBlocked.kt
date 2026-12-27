package om.hisn.core.ads

/**
 * آخر نطاقات إعلانات انحجبت (في الذاكرة بس، ما تنحفظ ولا تطلع من الجهاز).
 * فايدتها: لو تطبيق أو رابط خرب، المستخدم يشوف وش انحجب قبل شوي ويسمح له بضغطة.
 * الأحدث أول، بدون تكرار.
 */
class RecentBlocked(private val capacity: Int = 100) {
    private val items = LinkedHashMap<String, Long>(capacity * 2, 0.75f, true)

    @Synchronized
    fun add(domain: String, at: Long) {
        items.remove(domain)
        items[domain] = at
        while (items.size > capacity) items.remove(items.keys.first())
    }

    /** الأحدث أول. */
    @Synchronized
    fun snapshot(): List<Pair<String, Long>> = items.entries.map { it.key to it.value }.asReversed()

    @Synchronized
    fun remove(domain: String) { items.remove(domain) }

    @Synchronized
    fun clear() = items.clear()

    val size: Int @Synchronized get() = items.size
}
