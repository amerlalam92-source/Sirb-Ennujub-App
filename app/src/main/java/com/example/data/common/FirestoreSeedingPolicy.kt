package com.example.data.common

/**
 * سياسة تهيئة مستندات الإعدادات الافتراضية في Firestore.
 * لا يُسمح بالكتابة التلقائية إلا عندما يكون المستند غير موجود فعلياً على الخادم
 * (أي ليس مجرد لقطة من الذاكرة المؤقتة أثناء عدم الاتصال).
 */
object FirestoreSeedingPolicy {
    fun shouldSeedDefaults(exists: Boolean, fromCache: Boolean): Boolean {
        return !exists && !fromCache
    }
}
