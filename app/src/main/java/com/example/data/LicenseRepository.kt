package com.example.data

import android.content.Context
import android.util.Log
import androidx.annotation.Keep
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject

const val OWNER_ADMIN_EMAIL = "setramarcel63@gmail.com"

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write"),
}

fun handleFirestoreError(exception: Throwable, operationType: OperationType, path: String?): String {
    val causes = generateSequence(exception) { it.cause }
    val rootError = causes.firstOrNull { it is FirebaseFirestoreException }
        ?: causes.firstOrNull { it !is CancellationException }
        ?: exception

    val currentUser = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()
    val providerInfoList = currentUser?.providerData?.map { provider ->
        JSONObject().apply {
            put("providerId", provider.providerId)
            put("email", provider.email)
        }
    } ?: emptyList()

    val authInfoJson = JSONObject().apply {
        put("userId", currentUser?.uid)
        put("email", currentUser?.email)
        put("emailVerified", currentUser?.isEmailVerified)
        put("tenantId", currentUser?.tenantId)
        put("providerInfo", JSONArray(providerInfoList))
    }

    val errorInfoJson = JSONObject().apply {
        put("error", rootError.message ?: rootError.toString())
        put("operationType", operationType.value)
        put("path", path)
        put("authInfo", authInfoJson)
    }

    val jsonString = errorInfoJson.toString()
    Log.e("FirestoreError", "Firestore Error: $jsonString")
    return jsonString
}

@Keep
@IgnoreExtraProperties
data class LicenseCodeRecord(
    @DocumentId val id: String = "",
    val boundDeviceId: String = "",
    val boundUid: String = "",
    @ServerTimestamp val boundAt: Timestamp? = null,
    val status: String = "ACTIVE"
)

@Keep
@IgnoreExtraProperties
data class UserLicenseRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val codeHash: String = "",
    val deviceId: String = "",
    @ServerTimestamp val unlockedAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

sealed interface LicenseCheckResult {
    data class Unlocked(val codeHash: String) : LicenseCheckResult
    data object NeedsCode : LicenseCheckResult
    data class WrongDevice(val message: String) : LicenseCheckResult
    data class Error(val message: String) : LicenseCheckResult
}

sealed interface RedeemCodeResult {
    data class Success(val codeHash: String) : RedeemCodeResult
    data object InvalidCode : RedeemCodeResult
    data object AlreadyUsedByOtherDevice : RedeemCodeResult
    data class Error(val message: String) : RedeemCodeResult
}

class LicenseRepository(private val db: FirebaseFirestore) {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val auth = Firebase.auth

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Midira amin'ny Google aloha.")
    }

    fun isVerifiedOwner(): Boolean {
        val user = auth.currentUser ?: return false
        return user.email.equals(OWNER_ADMIN_EMAIL, ignoreCase = true) && user.isEmailVerified
    }

    suspend fun checkCurrentUserLicense(deviceId: String): LicenseCheckResult {
        val uid = auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: return LicenseCheckResult.NeedsCode
        val path = "users/$uid"
        return try {
            val snap = db.collection("users").document(uid).get().await()
            if (!snap.exists()) {
                return LicenseCheckResult.NeedsCode
            }
            val record = snap.toObject(UserLicenseRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: return LicenseCheckResult.NeedsCode
            if (record.deviceId == deviceId && record.codeHash.isNotBlank()) {
                val codeSnap = db.collection("license_codes").document(record.codeHash).get().await()
                if (!codeSnap.exists()) {
                    return LicenseCheckResult.NeedsCode
                }
                val boundDevice = codeSnap.getString("boundDeviceId").orEmpty()
                val boundUid = codeSnap.getString("boundUid").orEmpty()
                if (boundDevice == deviceId && boundUid == uid) {
                    LicenseCheckResult.Unlocked(record.codeHash)
                } else {
                    LicenseCheckResult.WrongDevice(
                        "Efa nifamatotra tamin'ny téléphone hafa ity code ity."
                    )
                }
            } else {
                LicenseCheckResult.WrongDevice(
                    "Efa nifamatotra tamin'ny téléphone hafa ity kaonty Google ity. Ampidiro code vaovao na mifandraisa amin'ny tompony."
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseFirestoreException) {
            handleFirestoreError(e, OperationType.GET, path)
            when (e.code) {
                FirebaseFirestoreException.Code.PERMISSION_DENIED -> LicenseCheckResult.NeedsCode
                else -> LicenseCheckResult.Error(e.localizedMessage ?: "Tsy afaka nifandray tamin'ny server.")
            }
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            LicenseCheckResult.Error(e.localizedMessage ?: "Tsy afaka nifandray tamin'ny server.")
        }
    }

    suspend fun redeemCode(rawCode: String, deviceId: String): RedeemCodeResult {
        val codeHash = AccessCodeManager.verifyAndGetHash(rawCode)
            ?: return RedeemCodeResult.InvalidCode

        val uid = try {
            requireUserId()
        } catch (e: Exception) {
            return RedeemCodeResult.Error(e.message ?: "Midira amin'ny Google aloha.")
        }

        val safeDeviceId = deviceId.trim().take(128).filter { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' }
        if (safeDeviceId.length < 4) {
            return RedeemCodeResult.Error("ID téléphone tsy mety.")
        }

        val codeRef = db.collection("license_codes").document(codeHash)
        val userRef = db.collection("users").document(uid)

        return try {
            db.runTransaction { tx ->
                val codeSnap = tx.get(codeRef)
                val userSnap = tx.get(userRef)

                if (codeSnap.exists()) {
                    val existingDevice = codeSnap.getString("boundDeviceId").orEmpty()
                    val existingUid = codeSnap.getString("boundUid").orEmpty()
                    if (existingDevice == safeDeviceId && existingUid == uid) {
                        if (!userSnap.exists()) {
                            tx.set(
                                userRef,
                                mapOf(
                                    "userId" to uid,
                                    "codeHash" to codeHash,
                                    "deviceId" to safeDeviceId,
                                    "unlockedAt" to FieldValue.serverTimestamp(),
                                    "updatedAt" to FieldValue.serverTimestamp()
                                )
                            )
                        }
                        return@runTransaction RedeemCodeResult.Success(codeHash)
                    } else {
                        return@runTransaction RedeemCodeResult.AlreadyUsedByOtherDevice
                    }
                }

                // Atomic single-device claim: both license_codes/{codeHash} and users/{uid} written together.
                tx.set(
                    codeRef,
                    mapOf(
                        "boundDeviceId" to safeDeviceId,
                        "boundUid" to uid,
                        "boundAt" to FieldValue.serverTimestamp(),
                        "status" to "ACTIVE"
                    )
                )
                if (!userSnap.exists()) {
                    tx.set(
                        userRef,
                        mapOf(
                            "userId" to uid,
                            "codeHash" to codeHash,
                            "deviceId" to safeDeviceId,
                            "unlockedAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                RedeemCodeResult.Success(codeHash)
            }.await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseFirestoreException) {
            handleFirestoreError(e, OperationType.WRITE, codeRef.path)
            when (e.code) {
                FirebaseFirestoreException.Code.PERMISSION_DENIED,
                FirebaseFirestoreException.Code.ALREADY_EXISTS -> RedeemCodeResult.AlreadyUsedByOtherDevice
                FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED ->
                    RedeemCodeResult.Error("Feno ny fetra androany (quota). Andramo rahampitso.")
                FirebaseFirestoreException.Code.UNAVAILABLE ->
                    RedeemCodeResult.Error("Tsy misy internet na tsy tratra ny server.")
                else -> RedeemCodeResult.Error(e.localizedMessage ?: "Nisy olana tamin'ny fanamarinana code.")
            }
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, codeRef.path)
            RedeemCodeResult.Error(e.localizedMessage ?: "Tsy afaka nifandray tamin'ny server.")
        }
    }

    suspend fun listClaimedCodes(): Result<List<LicenseCodeRecord>> {
        val path = "license_codes"
        return try {
            requireUserId()
            val snap = db.collection("license_codes").get().await()
            val list = snap.toObjects(
                LicenseCodeRecord::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ).sortedByDescending { it.boundAt?.seconds ?: 0L }
            Result.success(list)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun resetClaimedCode(codeHash: String, boundUid: String = ""): Result<Unit> {
        val path = "license_codes/$codeHash"
        return try {
            requireUserId()
            val batch = db.batch()
            batch.delete(db.collection("license_codes").document(codeHash))
            if (boundUid.isNotBlank()) {
                batch.delete(db.collection("users").document(boundUid))
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }
}
