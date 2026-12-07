package com.example.data.auth

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

/**
 * فئة مساعدة لتسجيل الدخول بحساب Google عبر Credential Manager API.
 */
class GoogleSignInHelper(private val context: Context) {

    @SuppressLint("DiscouragedApi")
    suspend fun getGoogleIdToken(activity: Activity): Result<String> {
        val webClientIdRes = context.resources.getIdentifier(
            "default_web_client_id",
            "string",
            context.packageName
        )
        val webClientId = if (webClientIdRes != 0) context.getString(webClientIdRes) else ""
        if (webClientId.isBlank()) {
            return Result.failure(IllegalStateException("إعدادات تسجيل الدخول بحساب Google غير متوفرة"))
        }

        val credentialManager = CredentialManager.create(activity)
        val signInWithGoogleOption = GetSignInWithGoogleOption.Builder(webClientId)
            .build()

        val request = GetCredentialRequest.Builder()
            .addCredentialOption(signInWithGoogleOption)
            .build()

        return try {
            val result = credentialManager.getCredential(
                request = request,
                context = activity
            )
            val credential = result.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val token = GoogleIdTokenCredential.createFrom(credential.data)
                Result.success(token.idToken)
            } else {
                Result.failure(Exception("نوع بيانات الاعتماد غير مدعوم"))
            }
        } catch (e: GetCredentialException) {
            Log.e("GoogleSignIn", "Error type: ${e.type}, message: ${e.message}", e)
            Result.failure(e)
        }
    }
}
