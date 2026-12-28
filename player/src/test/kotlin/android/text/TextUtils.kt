package android.text

/** Android's own does nothing in a unit test, and Media3 asks it what kind of track a format is of. */
object TextUtils {
    @JvmStatic
    fun isEmpty(text: CharSequence?): Boolean = text.isNullOrEmpty()

    @JvmStatic
    fun equals(a: CharSequence?, b: CharSequence?): Boolean = if (a == null || b == null) a === b else a.contentEquals(b)
}
