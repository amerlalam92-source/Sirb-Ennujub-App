package com.example.data.firestore

import android.util.Log
import com.google.firebase.firestore.DocumentSnapshot

/**
 * دالة تحويل آمنة لمستند Firestore تلتقط أخطاء عدم تطابق الأنواع أثناء التشغيل
 * دون تسجيل أي بيانات حساسة للمستخدمين أو قيم الحقول.
 */
inline fun <reified T : Any> DocumentSnapshot.toObjectOrNull(tag: String): T? =
    try {
        toObject(T::class.java)
    } catch (e: RuntimeException) {
        Log.w(tag, "Skipping malformed document $id: ${e.javaClass.simpleName}")
        null
    }
