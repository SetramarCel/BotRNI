package com.example.data

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import java.security.MessageDigest

object AccessCodeManager {

    private const val HASH_SALT = "falieryzaoahhh_v1:"

    // Salted SHA-256 hashes of the 30 issued access codes (no plaintext codes stored in the APK)
    private val VALID_CODE_HASHES = setOf(
        "36301ec974797920941e856d3c847f0cc6c19f25338a55cbf13de98b68ecc074",
        "049109e3fdd9586b37823978a59f61ec803fd0808670b7117a6341bd08d756c3",
        "d30bb6e3e675a2ff1ca6d3b6c531f6004a53cc5fd7db125744cbf403d6c88c9e",
        "718515d85d82598ca3577e5b50f38d88496d9b0ae6767ab7cd0ab24d324b70d0",
        "060777994032f60fa74c2d6b24d9c6d159eae1163dd61e135199d01a75902f13",
        "9a50d7b9e3a10e73f9b075d29e6bc561621d0d524dfe6487ccaf445561394060",
        "881791d05a62c5a5b72c8f061fee2ccebf4e46a7ce931221bc8e815824e6aace",
        "52acfdeb418b35852e3f1cedb1b252db2317b64791597326e550b812447673a4",
        "3795318f5a02bbc94c1d19fb493a75775c7bc639f3e07ba0069a4893dc31f913",
        "ed3fe2c8175931a4198f841bf7e0faccf1590f0316c0e357da01b59b0a30f353",
        "919a3a7e55710805af85f0c9fa314c0365ee105fb1901070bef60e1280638332",
        "00a5b0490594da9cace928c673d75430d59b38276240484c52578ee0de88b459",
        "9144322099c7a279bb851c5922bef12c8d86a4a400f5a6ac3afa1c243921d33d",
        "2a0729ded166cece2b605ab51daf896423db8da5f84a16f5159b551eecb9eb44",
        "e6f288afc9a7a153fd41c67ed30280013ebcf10b8632209c4e4a4eb7179acb1f",
        "d59e8b2a47412b659a469ceff771bcef21a097675bfad6b2b64a5f08758fc3db",
        "4424fc3b878742c17f328de4dc10e9fda4754eb196e13fc7dfffd9ef1a978f79",
        "e5bded9fc6a02f3b4655e898a7a63ca435a40a187db3fe8e8ad3ed47b3941829",
        "bc4e211011dbe069544eddf664cf0946fe5e76b9e7e9c1f5136537c4a1285587",
        "4d1977f52e2c762059ffc81818aa0e6eb0f8e94d818cf4dbd41bf3feeb1b7bee",
        "133d16892c4aadae613a05f48de66999559e38aed44f80ae4156af61e4b40a08",
        "b5243377e147df134ef1afe2b918de1a109c73ef84432ff1b9aaa3af30c1d732",
        "ef1bc12799c4ee056848b4d5c5debe7e48b197a2a996eeacfebeb5f042c6415f",
        "2b6bc96a0a8142ee8c2fefc17f581cf6b0df4ebe6c79ccc7a1ea52bf40c9d845",
        "94382c3be6f39db8527cec8580467badebac5402862db924445a352022e0c203",
        "5287c2e571dd8074ff0c80dc38871476b108ed93988a91cb07548420bb38e6b8",
        "73a14afacccbe7947d83dfc5b91e7f99d6b9cd9f27d0cd3de18f6ecda55d7def",
        "b6c5cc32256d94d00b41256d3fafef426a080cc594760ecb30486e412fba4baf",
        "63704d13680481318a0a20252b6c6bd6e4c96d8a8ba60aa1e78bd4b52160151e",
        "ab78108b5e9290f3fbc025bdd8aa18582edac86eceed2f4730f1db551877aec3"
    )

    fun normalizeCode(raw: String): String {
        return raw.trim()
            .uppercase()
            .replace(" ", "")
            .replace('–', '-')
            .replace('—', '-')
    }

    fun hashCodeValue(normalized: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest((HASH_SALT + normalized).toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun verifyAndGetHash(raw: String): String? {
        val normalized = normalizeCode(raw)
        if (normalized.length < 10) return null
        val candidateBytes = hashCodeValue(normalized).toByteArray(Charsets.UTF_8)
        for (validHash in VALID_CODE_HASHES) {
            if (MessageDigest.isEqual(candidateBytes, validHash.toByteArray(Charsets.UTF_8))) {
                return validHash
            }
        }
        return null
    }

    fun isUnlockedForDevice(storedHash: String?, storedDeviceId: String?, currentDeviceId: String): Boolean {
        if (storedHash.isNullOrBlank() || storedDeviceId.isNullOrBlank()) return false
        if (storedDeviceId != currentDeviceId) return false
        val storedBytes = storedHash.toByteArray(Charsets.UTF_8)
        return VALID_CODE_HASHES.any { validHash ->
            MessageDigest.isEqual(storedBytes, validHash.toByteArray(Charsets.UTF_8))
        }
    }

    @SuppressLint("HardwareIds")
    fun getDeviceId(context: Context): String {
        val rawId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty().trim()
        return rawId.ifBlank { "device-${context.packageName}" }
    }
}
