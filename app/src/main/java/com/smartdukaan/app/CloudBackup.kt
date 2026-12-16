package com.smartdukaan.app

import android.content.Context
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore

/**
 * First sign-in sync is deliberately conservative:
 * existing cloud documents are restored locally; missing cloud documents
 * are initialized from the device's current local data.
 */
internal object CloudBackup {
    @Volatile private var readyUid: String? = null

    fun clearSession() {
        readyUid = null
    }

    fun sync(context: Context, uid: String, onComplete: (String?) -> Unit) {
        readyUid = null
        val keys = listOf("products", "customers", "sales")
        val preferences = context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE)
        val backup = FirebaseFirestore.getInstance()
            .collection("users").document(uid).collection("backup")

        fun syncNext(index: Int) {
            if (index >= keys.size) {
                readyUid = uid
                onComplete(null)
                return
            }

            val key = keys[index]
            backup.document(key).get()
                .addOnSuccessListener { snapshot ->
                    if (snapshot.exists()) {
                        val cloudJson = snapshot.getString("json")
                        if (cloudJson == null) {
                            onComplete("Cloud backup for $key is missing its data. Your phone data was left unchanged.")
                        } else {
                            preferences.edit().putString(key, cloudJson).apply()
                            syncNext(index + 1)
                        }
                    } else {
                        val localJson = preferences.getString(key, "[]") ?: "[]"
                        val payload = hashMapOf<String, Any>(
                            "json" to localJson,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        backup.document(key).set(payload)
                            .addOnSuccessListener { syncNext(index + 1) }
                            .addOnFailureListener { error ->
                                onComplete(error.localizedMessage ?: "Could not create the $key cloud backup.")
                            }
                    }
                }
                .addOnFailureListener { error ->
                    onComplete(error.localizedMessage ?: "Could not read the $key cloud backup.")
                }
        }

        syncNext(0)
    }

    fun push(context: Context, key: String) {
        val uid = readyUid ?: return
        val currentUid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
        if (currentUid != uid) return

        val json = context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE)
            .getString(key, "[]") ?: "[]"
        val payload = hashMapOf<String, Any>(
            "json" to json,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        FirebaseFirestore.getInstance()
            .collection("users").document(uid)
            .collection("backup").document(key)
            .set(payload)
    }
}
