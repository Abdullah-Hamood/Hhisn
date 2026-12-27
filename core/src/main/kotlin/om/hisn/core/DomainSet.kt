package om.hisn.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * مجموعة نطاقات مضغوطة: نخزن بصمة 64 بت لكل نطاق في مصفوفة مرتبة، والبحث ثنائي.
 * مليون نطاق ≈ 8 ميجابايت ذاكرة بدل 60+ لو خزّناها نصوص.
 */
class DomainSet private constructor(private val hashes: LongArray) {

    val size: Int get() = hashes.size

    fun containsExact(domain: String): Boolean = hashes.binarySearch(Domains.hash64(domain)) >= 0

    /** صحيح لو النطاق أو أي أب له موجود. */
    fun matches(domain: String): Boolean = Domains.selfAndParents(domain).any { containsExact(it) }

    /** اتحاد مجموعتين (المصفوفتين مرتبتين، فالدمج خطّي بدون فرز). */
    fun union(other: DomainSet): DomainSet {
        if (other.size == 0) return this
        if (size == 0) return other
        val a = hashes; val b = other.hashes
        val out = LongArray(a.size + b.size)
        var i = 0; var j = 0; var w = 0
        while (i < a.size || j < b.size) {
            val v = when {
                j >= b.size -> a[i++]
                i >= a.size -> b[j++]
                a[i] < b[j] -> a[i++]
                a[i] > b[j] -> b[j++]
                else -> { j++; a[i++] }
            }
            out[w++] = v
        }
        return DomainSet(out.copyOf(w))
    }

    /** نفس المجموعة بدون أي بصمة موجودة في [other]. */
    fun minus(other: DomainSet): DomainSet {
        if (other.size == 0 || size == 0) return this
        val out = LongArray(size)
        var w = 0
        for (h in hashes) if (other.hashes.binarySearch(h) < 0) out[w++] = h
        return if (w == size) this else DomainSet(out.copyOf(w))
    }

    fun writeTo(out: OutputStream) {
        val d = DataOutputStream(out.buffered())
        d.writeInt(MAGIC)
        d.writeInt(hashes.size)
        for (h in hashes) d.writeLong(h)
        d.flush()
    }

    companion object {
        private const val MAGIC = 0x48534e31 // "HSN1"

        val EMPTY = DomainSet(LongArray(0))

        fun of(domains: Iterable<String>): DomainSet = fromSequence(domains.asSequence())

        /** من بصمات جاهزة (أي ترتيب، فيها مكرر عادي). */
        fun fromHashes(src: LongArray, count: Int = src.size): DomainSet {
            val sorted = src.copyOf(count)
            sorted.sort()
            var w = 0
            for (i in sorted.indices) {
                if (w == 0 || sorted[i] != sorted[w - 1]) sorted[w++] = sorted[i]
            }
            return DomainSet(if (w == sorted.size) sorted else sorted.copyOf(w))
        }

        /** يدمج مجموعة مجموعات. */
        fun unionAll(sets: Iterable<DomainSet>): DomainSet = sets.fold(EMPTY) { acc, s -> acc.union(s) }

        /**
         * [expected]: عدد تقريبي (أو مضبوط) للنطاقات. لو مضبوط، الذاكرة تكون مصفوفة وحدة بس
         * (مهم للجوالات اللي ذاكرة التطبيق فيها صغيرة: مليون نطاق ≈ 8 ميجا).
         */
        fun fromSequence(domains: Sequence<String>, expected: Int = 1 shl 16): DomainSet {
            var arr = LongArray(maxOf(expected, 16))
            var n = 0
            for (raw in domains) {
                val d = Domains.normalize(raw) ?: continue
                if (n == arr.size) arr = arr.copyOf(arr.size + maxOf(arr.size / 4, 1024))
                arr[n++] = Domains.hash64(d)
            }
            java.util.Arrays.sort(arr, 0, n) // فرز في نفس المصفوفة بدون نسخة ثانية
            // إزالة المكرر
            var w = 0
            for (i in 0 until n) {
                if (w == 0 || arr[i] != arr[w - 1]) arr[w++] = arr[i]
            }
            return DomainSet(if (w == arr.size) arr else arr.copyOf(w))
        }

        fun readFrom(input: InputStream): DomainSet = readData(DataInputStream(input.buffered()))

        /** يقرأ من مجرى بيانات قائم (لما يكون في الملف أكثر من مجموعة ورا بعض). */
        fun readData(d: DataInputStream): DomainSet {
            require(d.readInt() == MAGIC) { "ملف القائمة تالف" }
            val n = d.readInt()
            require(n in 0..20_000_000) { "حجم القائمة غير منطقي" }
            val arr = LongArray(n) { d.readLong() }
            for (i in 1 until n) require(arr[i - 1] < arr[i]) { "القائمة غير مرتبة" }
            return DomainSet(arr)
        }
    }
}
