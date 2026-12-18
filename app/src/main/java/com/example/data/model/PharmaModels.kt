package com.example.data.model

import androidx.annotation.Keep
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Entity(tableName = "pdf_documents")
data class PdfDocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val fileName: String,
    val localPath: String,
    val pageCount: Int,
    val sizeBytes: Long,
    val sourceOrigin: String, // "Phone / Drive"
    val selectedForAi: Boolean = true,
    val addedAtMillis: Long = System.currentTimeMillis()
)

@Entity(tableName = "fda_483_records")
data class Fda483RecordEntity(
    @PrimaryKey val obsNumber: String, // e.g., "483-001"
    val year: Int,
    val company: String,
    val category: String, // Data Integrity, Deviations, Validation, Equipment, Documentation, OOS/OOT
    val title: String,
    val citation: String, // e.g., "21 CFR 211.188 / ICH Q7 7.1.4"
    val summary: String,
    val preventiveControl: String,
    val syncedToCloud: Boolean = false,
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Entity(tableName = "compliance_history")
data class ComplianceHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val entryType: String, // "QA", "SITUATION", "DOCUMENT"
    val questionOrTopic: String,
    val answerBody: String,
    val referenceText: String,
    val exampleText: String,
    val sourceText: String,
    val createdAtMillis: Long = System.currentTimeMillis()
)

@Keep
@IgnoreExtraProperties
data class Synced483Record(
    @DocumentId val id: String = "",
    val userId: String = "",
    val obsNumber: String = "",
    val year: Long = 2025L,
    val company: String = "",
    val category: String = "",
    val title: String = "",
    val citation: String = "",
    val summary: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ComplianceNoteRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val noteType: String = "QA",
    val title: String = "",
    val body: String = "",
    val reference: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

data class ComplianceQaMessage(
    val id: String,
    val isFromUser: Boolean,
    val questionOrText: String,
    val reference: String = "",
    val example: String = "",
    val source: String = "",
    val isStreaming: Boolean = false
)

data class ComplianceQaStructuredAnswer(
    val answer: String,
    val reference: String,
    val example: String,
    val source: String
)

data class SimilarCaseMatch(
    val citationLabel: String, // e.g., "FDA 483 – 2023" or "ICH Q7 – 7.1.4"
    val detail: String
)

data class SituationAnalysisResult(
    val situationSummary: String,
    val regulatoryRiskLevel: String, // HIGH, MODERATE, LOW
    val similarCases: List<SimilarCaseMatch>,
    val rootCauseAndImpact: String,
    val immediateCapaSteps: List<String>,
    val primaryReference: String
)

enum class DocumentDraftType(val label: String) {
    SOP("Draft SOP"),
    PROTOCOL("Draft Protocol"),
    ANSWER_PDF("Export Answer as PDF")
}

data class DraftedDocumentResult(
    val docType: DocumentDraftType,
    val title: String,
    val docNumber: String,
    val sections: List<Pair<String, String>>,
    val rawText: String
)
