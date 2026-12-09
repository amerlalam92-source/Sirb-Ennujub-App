package com.example.domain.auth.usecases

import com.example.domain.auth.AuthRepository

/**
 * حالة استخدام للتحقق من شروط الانتقال التلقائي للرئاسة وتنفيذه عند تحقق غياب القائد الرئيسي لأكثر من 7 أيام.
 */
class CheckAndExecuteAutoSuccessionUseCase(
    private val authRepository: AuthRepository
) {
    suspend operator fun invoke(): Result<Boolean> {
        return authRepository.checkAndExecuteAutoSuccession()
    }
}
