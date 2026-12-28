package android.util

/** Android's own does nothing in a unit test, and Media3's file readers pass their answers in it. */
class Pair<F, S>(@JvmField val first: F, @JvmField val second: S) {
    companion object {
        @JvmStatic
        fun <A, B> create(a: A, b: B): Pair<A, B> = Pair(a, b)
    }
}
