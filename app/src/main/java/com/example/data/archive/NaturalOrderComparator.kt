package com.example.data.archive

/**
 * Natural alphanumeric comparator so comic pages sort as
 * page_1.jpg, page_2.jpg, page_10.jpg instead of page_1, page_10, page_2.
 */
object NaturalOrderComparator : Comparator<String> {
    override fun compare(a: String?, b: String?): Int {
        if (a == b) return 0
        if (a == null) return -1
        if (b == null) return 1

        var ia = 0
        var ib = 0
        val lenA = a.length
        val lenB = b.length

        while (ia < lenA && ib < lenB) {
            val ca = a[ia]
            val cb = b[ib]

            if (ca.isDigit() && cb.isDigit()) {
                var numStartA = ia
                while (ia < lenA && a[ia].isDigit()) ia++
                var numStartB = ib
                while (ib < lenB && b[ib].isDigit()) ib++

                // Skip leading zeros for numeric comparison
                while (numStartA < ia - 1 && a[numStartA] == '0') numStartA++
                while (numStartB < ib - 1 && b[numStartB] == '0') numStartB++

                val digitsA = ia - numStartA
                val digitsB = ib - numStartB
                if (digitsA != digitsB) return digitsA.compareTo(digitsB)

                for (k in 0 until digitsA) {
                    val diff = a[numStartA + k].compareTo(b[numStartB + k])
                    if (diff != 0) return diff
                }
            } else {
                val diff = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (diff != 0) return diff
                ia++
                ib++
            }
        }
        return (lenA - ia).compareTo(lenB - ib)
    }
}
