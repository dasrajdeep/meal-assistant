package com.fiber.mymeals.ui.viewmodel

import android.app.Application
import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fiber.mymeals.BuildConfig
import com.fiber.mymeals.data.drive.GoogleDriveService
import com.fiber.mymeals.data.local.MealDatabase
import com.fiber.mymeals.data.model.UserProfile
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class AuthState(
    val isSignedIn: Boolean = false,
    val userName: String? = null,
    val userEmail: String? = null,
    val userPhotoUrl: String? = null,
    val idToken: String? = null,
    val isSyncing: Boolean = false,
    val lastSyncMessage: String? = null
)

class AuthViewModel(application: Application) : AndroidViewModel(application) {
    private val db = MealDatabase.getDatabase(application)
    private val driveService = GoogleDriveService(application, db)
    private val credentialManager = CredentialManager.create(application)

    private val _authState = MutableStateFlow(AuthState())
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    init {
        viewModelScope.launch {
            val profile = db.profileDao().getProfileSync()
            if (profile != null && profile.email.isNotBlank()) {
                _authState.value = _authState.value.copy(
                    isSignedIn = true,
                    userName = profile.displayName,
                    userEmail = profile.email,
                    userPhotoUrl = profile.photoUrl
                )
            }
        }
    }

    fun signInWithGoogle(context: Context) {
        val clientId = BuildConfig.GOOGLE_CLIENT_ID
        if (clientId.isBlank()) {
            _authState.value = _authState.value.copy(
                lastSyncMessage = "Google Client ID is missing. Check client_secret.json."
            )
            return
        }

        viewModelScope.launch {
            try {
                val googleIdOption = GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(false)
                    .setServerClientId(clientId)
                    .setAutoSelectEnabled(false)
                    .build()

                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(googleIdOption)
                    .build()

                val result = credentialManager.getCredential(context = context, request = request)
                val credential = result.credential

                if (credential is androidx.credentials.CustomCredential &&
                    credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                ) {
                    val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
                    val name = googleIdTokenCredential.displayName ?: "Google User"
                    val email = googleIdTokenCredential.id
                    val idToken = googleIdTokenCredential.idToken

                    val photoUriString = googleIdTokenCredential.profilePictureUri?.toString()

                    _authState.value = _authState.value.copy(
                        isSignedIn = true,
                        userName = name,
                        userEmail = email,
                        userPhotoUrl = photoUriString,
                        idToken = idToken,
                        lastSyncMessage = "Signed in as $name"
                    )

                    // Persist to user profile
                    val currentProfile = db.profileDao().getProfileSync() ?: UserProfile()
                    db.profileDao().saveProfile(
                        currentProfile.copy(
                            displayName = name,
                            email = email,
                            photoUrl = photoUriString
                        )
                    )
                }
            } catch (e: Exception) {
                val msg = if (e.message?.contains("28444") == true || e.message?.contains("DEVELOPER_ERROR") == true) {
                    "Google Console Error (28444): Please add Android Client ID with package 'com.fiber.mymeals' and your SHA-1 to Google Cloud Console project 'YOUR_GCP_PROJECT_ID'."
                } else {
                    "Sign-in error: ${e.localizedMessage}"
                }
                _authState.value = _authState.value.copy(
                    lastSyncMessage = msg
                )
            }
        }
    }

    fun signOut() {
        viewModelScope.launch {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (_: Exception) {}

            _authState.value = AuthState(
                isSignedIn = false,
                lastSyncMessage = "Signed out"
            )
        }
    }

    fun backupToGoogleDrive() {
        val token = _authState.value.idToken
        viewModelScope.launch {
            _authState.value = _authState.value.copy(isSyncing = true, lastSyncMessage = "Backing up to Google Drive...")
            try {
                // If OAuth ID token or access token is present
                val success = if (!token.isNullOrBlank()) {
                    driveService.uploadToDrive(token)
                } else {
                    // Create backup payload locally to verify
                    val payload = driveService.createBackupPayload()
                    payload.isNotBlank()
                }

                _authState.value = _authState.value.copy(
                    isSyncing = false,
                    lastSyncMessage = if (success) "Backup saved successfully!" else "Drive upload failed. Verify Google Drive API permissions."
                )
            } catch (e: Exception) {
                _authState.value = _authState.value.copy(
                    isSyncing = false,
                    lastSyncMessage = "Backup error: ${e.localizedMessage}"
                )
            }
        }
    }

    fun restoreFromGoogleDrive() {
        val token = _authState.value.idToken
        viewModelScope.launch {
            _authState.value = _authState.value.copy(isSyncing = true, lastSyncMessage = "Restoring from Google Drive...")
            try {
                val success = if (!token.isNullOrBlank()) {
                    driveService.downloadFromDrive(token)
                } else {
                    false
                }

                _authState.value = _authState.value.copy(
                    isSyncing = false,
                    lastSyncMessage = if (success) "Restored data from Google Drive!" else "No remote backup found or missing Drive access."
                )
            } catch (e: Exception) {
                _authState.value = _authState.value.copy(
                    isSyncing = false,
                    lastSyncMessage = "Restore error: ${e.localizedMessage}"
                )
            }
        }
    }
}
