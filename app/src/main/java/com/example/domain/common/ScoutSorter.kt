package com.example.domain.common

import com.example.domain.scout.Scout
import java.text.Collator
import java.util.Locale

/**
 * أداة الترتيب الأبجدي الموحدة للأشبال وأسمائهم وفق اللغة العربية (ar-DZ)
 */
object ScoutSorter {
    private val threadLocalCollator: ThreadLocal<Collator> = object : ThreadLocal<Collator>() {
        override fun initialValue(): Collator {
            return Collator.getInstance(Locale("ar", "DZ")).apply {
                strength = Collator.PRIMARY
            }
        }
    }

    private fun collator(): Collator =
        threadLocalCollator.get() ?: Collator.getInstance(Locale("ar", "DZ")).apply {
            strength = Collator.PRIMARY
        }

    fun sortScouts(scouts: List<Scout>): List<Scout> {
        val c = collator()
        return scouts.sortedWith { s1, s2 ->
            val name1 = s1.fullName.ifBlank { "${s1.name} ${s1.surname}".trim() }
            val name2 = s2.fullName.ifBlank { "${s2.name} ${s2.surname}".trim() }
            c.compare(name1, name2)
        }
    }

    fun compareNames(n1: String, n2: String): Int = collator().compare(n1, n2)
}
