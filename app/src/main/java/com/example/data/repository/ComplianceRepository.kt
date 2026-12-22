package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.data.local.Fda483SeedCatalog
import com.example.data.local.GmpDatabase
import com.example.data.model.ComplianceHistoryEntity
import com.example.data.model.Fda483RecordEntity
import com.example.data.model.PdfDocumentEntity
import com.example.data.model.Synced483Record
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.tasks.await

class ComplianceRepository(
    private val db: GmpDatabase,
    private val firestore: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        db = GmpDatabase.getInstance(context),
        firestore = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    val pdfDocuments: Flow<List<PdfDocumentEntity>> = db.pdfDao().observeAll()
    val fda483Records: Flow<List<Fda483RecordEntity>> = db.fda483Dao().observeAll()
    val complianceHistory: Flow<List<ComplianceHistoryEntity>> = db.historyDao().observeRecent()

    suspend fun ensureSeeded483Data() {
        if (db.fda483Dao().getAllOnce().isEmpty()) {
            db.fda483Dao().insertAll(Fda483SeedCatalog.defaultRecords)
        }
    }

    suspend fun getAll483Once(): List<Fda483RecordEntity> = db.fda483Dao().getAllOnce()

    suspend fun getSelectedPdfsForAi(): List<PdfDocumentEntity> = db.pdfDao().getSelectedForAi()

    suspend fun savePdfDocument(doc: PdfDocumentEntity): Long = db.pdfDao().insert(doc)

    suspend fun setPdfSelectedForAi(id: Long, selected: Boolean) =
        db.pdfDao().setSelectedForAi(id, selected)

    suspend fun deletePdfDocument(id: Long) = db.pdfDao().deleteById(id)

    suspend fun addLocal483Record(record: Fda483RecordEntity) {
        db.fda483Dao().upsert(record)
    }

    suspend fun deleteLocal483Record(obsNumber: String) {
        db.fda483Dao().deleteByObsNumber(obsNumber)
        val uid = auth.currentUser?.uid
        if (!uid.isNullOrBlank()) {
            val safeId = obsNumber.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
            val path = "users/$uid/fda_483_records/$safeId"
            try {
                firestore.collection("users").document(uid)
                    .collection("fda_483_records").document(safeId)
                    .delete().await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleFirestoreError(e, OperationType.DELETE, path)
            }
        }
    }

    suspend fun saveHistoryEntry(
        entryType: String,
        questionOrTopic: String,
        answerBody: String,
        referenceText: String,
        exampleText: String,
        sourceText: String
    ) {
        db.historyDao().insert(
            ComplianceHistoryEntity(
                entryType = entryType,
                questionOrTopic = questionOrTopic,
                answerBody = answerBody,
                referenceText = referenceText,
                exampleText = exampleText,
                sourceText = sourceText
            )
        )

        val uid = auth.currentUser?.uid ?: return
        val docRef = firestore.collection("users").document(uid)
            .collection("compliance_notes").document()
        try {
            val payload = mapOf(
                "userId" to uid,
                "noteType" to entryType.take(16),
                "title" to questionOrTopic.trim().take(160).ifEmpty { "Compliance Entry" },
                "body" to answerBody.trim().take(4000).ifEmpty { "Completed" },
                "reference" to referenceText.trim().take(240),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
        }
    }

    suspend fun deleteHistoryEntry(id: Long) = db.historyDao().deleteById(id)

    /**
     * Explicit user-triggered sync ("Sync Now") between offline Room SQLite and Cloud Firestore.
     * Strictly requires an authenticated Google user.
     */
    suspend fun sync483RecordsWithCloud(): Result<Int> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Sign in with Google in Settings to sync records with the cloud."))

        val collectionRef = firestore.collection("users")
            .document(uid)
            .collection("fda_483_records")

        return try {
            val localRecords = db.fda483Dao().getAllOnce()
            val remoteSnapshot = collectionRef.get().await()
            val remoteMap = remoteSnapshot.documents.mapNotNull { doc ->
                doc.toObject(Synced483Record::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?.let { doc.id to it }
            }.toMap()

            // Push local records to Firestore if not yet present remotely
            localRecords.forEach { local ->
                val safeId = local.obsNumber.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
                if (safeId.isNotBlank()) {
                    val docRef = collectionRef.document(safeId)
                    if (!remoteMap.containsKey(safeId)) {
                        val payload = mapOf(
                            "userId" to uid,
                            "obsNumber" to local.obsNumber.take(40),
                            "year" to local.year.toLong(),
                            "company" to local.company.take(140).ifEmpty { "Unlisted" },
                            "category" to local.category.take(80).ifEmpty { "General" },
                            "title" to local.title.take(140).ifEmpty { "Observation" },
                            "citation" to local.citation.take(120),
                            "summary" to local.summary.take(1200).ifEmpty { "Observation details" },
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        docRef.set(payload).await()
                    }
                }
            }

            // Pull any cloud-only records into local offline Room DB
            val localKeys = localRecords.map { it.obsNumber }.toSet()
            remoteMap.values.forEach { remote ->
                if (remote.obsNumber.isNotBlank() && remote.obsNumber !in localKeys) {
                    db.fda483Dao().upsert(
                        Fda483RecordEntity(
                            obsNumber = remote.obsNumber,
                            year = remote.year.toInt(),
                            company = remote.company,
                            category = remote.category,
                            title = remote.title,
                            citation = remote.citation,
                            summary = remote.summary,
                            preventiveControl = "Review CAPA and audit trail controls per ${remote.citation}.",
                            syncedToCloud = true
                        )
                    )
                }
            }

            db.fda483Dao().markAllSynced()
            val finalCount = db.fda483Dao().getAllOnce().size
            Result.success(finalCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, collectionRef.path)
            Result.failure(e)
        }
    }
}
