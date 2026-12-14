package com.example.domain.activity.usecases

import com.example.domain.activity.ActivityRepository
import com.example.domain.activity.DeleteActivityOptions

class DeleteActivityUseCase(
    private val repository: ActivityRepository
) {
    suspend operator fun invoke(
        id: String,
        options: DeleteActivityOptions = DeleteActivityOptions()
    ): Result<Unit> = if (options.allowLegacyOverride) {
        repository.deleteActivity(id, options)
    } else {
        repository.deleteActivity(id)
    }
}
