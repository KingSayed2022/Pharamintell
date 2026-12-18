package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.data.model.ComplianceHistoryEntity
import com.example.data.model.Fda483RecordEntity
import com.example.data.model.PdfDocumentEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PdfDocumentDao {
    @Query("SELECT * FROM pdf_documents ORDER BY addedAtMillis DESC")
    fun observeAll(): Flow<List<PdfDocumentEntity>>

    @Query("SELECT * FROM pdf_documents WHERE selectedForAi = 1 ORDER BY addedAtMillis DESC")
    suspend fun getSelectedForAi(): List<PdfDocumentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(doc: PdfDocumentEntity): Long

    @Query("UPDATE pdf_documents SET selectedForAi = :selected WHERE id = :id")
    suspend fun setSelectedForAi(id: Long, selected: Boolean)

    @Query("DELETE FROM pdf_documents WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface Fda483Dao {
    @Query("SELECT * FROM fda_483_records ORDER BY year DESC, obsNumber ASC")
    fun observeAll(): Flow<List<Fda483RecordEntity>>

    @Query("SELECT * FROM fda_483_records ORDER BY year DESC, obsNumber ASC")
    suspend fun getAllOnce(): List<Fda483RecordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(records: List<Fda483RecordEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: Fda483RecordEntity)

    @Query("UPDATE fda_483_records SET syncedToCloud = :synced WHERE obsNumber = :obsNumber")
    suspend fun markSynced(obsNumber: String, synced: Boolean)

    @Query("UPDATE fda_483_records SET syncedToCloud = 1")
    suspend fun markAllSynced()

    @Query("DELETE FROM fda_483_records WHERE obsNumber = :obsNumber")
    suspend fun deleteByObsNumber(obsNumber: String)
}

@Dao
interface ComplianceHistoryDao {
    @Query("SELECT * FROM compliance_history ORDER BY createdAtMillis DESC LIMIT 40")
    fun observeRecent(): Flow<List<ComplianceHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: ComplianceHistoryEntity): Long

    @Query("DELETE FROM compliance_history WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Database(
    entities = [
        PdfDocumentEntity::class,
        Fda483RecordEntity::class,
        ComplianceHistoryEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class GmpDatabase : RoomDatabase() {
    abstract fun pdfDao(): PdfDocumentDao
    abstract fun fda483Dao(): Fda483Dao
    abstract fun historyDao(): ComplianceHistoryDao

    companion object {
        @Volatile
        private var INSTANCE: GmpDatabase? = null

        fun getInstance(context: Context): GmpDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    GmpDatabase::class.java,
                    "gmpilot_offline.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}

object Fda483SeedCatalog {
    val defaultRecords: List<Fda483RecordEntity> = listOf(
        Fda483RecordEntity(
            obsNumber = "483-001",
            year = 2025,
            company = "Sun Pharma",
            category = "Data Integrity",
            title = "Data Integrity – Records",
            citation = "21 CFR 211.68(b) / FDA DI Q&A Q3",
            summary = "Electronic audit trails on chromatographic workstations and standalone analytical balances were disabled or lacked periodic QA review prior to batch release.",
            preventiveControl = "Enable immutable audit trails on all GxP instruments, enforce unique user credentials, and require documented QA audit-trail review in batch release checklists."
        ),
        Fda483RecordEntity(
            obsNumber = "483-002",
            year = 2025,
            company = "Apex Biopharma",
            category = "Deviations",
            title = "Deviations & CAPA",
            citation = "21 CFR 211.192 / ICH Q10",
            summary = "Unexplained discrepancies in active ingredient yield and recurring equipment alarms were closed without documented root cause investigation or effectiveness checks.",
            preventiveControl = "Mandate structured root-cause analysis (5-Why / Fishbone), extend investigations to potentially impacted batches, and verify CAPA effectiveness at 90 days."
        ),
        Fda483RecordEntity(
            obsNumber = "483-003",
            year = 2024,
            company = "MedCore Labs",
            category = "Validation",
            title = "Process & Cleaning Validation",
            citation = "21 CFR 211.100(a) / ICH Q7 12.7",
            summary = "Cleaning validation for multi-product API equipment did not evaluate worst-case solubility residues or hold-time limits after batch changeover.",
            preventiveControl = "Execute worst-case residue swab/rinse protocols across dirty-hold and clean-hold durations with validated analytical recovery factors."
        ),
        Fda483RecordEntity(
            obsNumber = "483-004",
            year = 2024,
            company = "Novus Remedies",
            category = "Equipment",
            title = "Equipment Calibration & Log",
            citation = "21 CFR 211.67 / 21 CFR 211.182",
            summary = "Analytical balances and differential pressure gauges were used past scheduled calibration due dates, and equipment use logs lacked contemporaneous cleaning signatures.",
            preventiveControl = "Implement automated LIMS/CMMS lockout for overdue instruments and require dual contemporaneous verification in equipment usage logs."
        ),
        Fda483RecordEntity(
            obsNumber = "483-005",
            year = 2024,
            company = "ABC Pharma",
            category = "Documentation",
            title = "CGMP – Documentation & BMR",
            citation = "21 CFR 211.188 / ICH Q7 7.1.4",
            summary = "Batch Manufacturing Records (BMR) for API batches contained missing operator/verifier signatures, backdated entries, and uncontrolled loose printouts.",
            preventiveControl = "Issue sequentially numbered, controlled BMRs, enforce ALCOA+ contemporaneous dual signatures, and reconcile all printed analytical worksheets."
        ),
        Fda483RecordEntity(
            obsNumber = "483-006",
            year = 2024,
            company = "Veritas Formulations",
            category = "OOS/OOT",
            title = "OOS/OOT Investigation",
            citation = "21 CFR 211.160 / FDA OOS Guidance",
            summary = "Out-of-specification (OOS) dissolution and impurity results were invalidated by repeating sample injections ('testing into compliance') without an assignable lab error.",
            preventiveControl = "Follow strict Phase I/Phase II OOS procedures; preserve original test solutions and forbid retesting to override failing results without documented QA-approved error."
        ),
        Fda483RecordEntity(
            obsNumber = "483-007",
            year = 2023,
            company = "XYZ Labs",
            category = "Documentation",
            title = "Incomplete Batch Records",
            citation = "21 CFR 211.188(b)",
            summary = "Critical process parameters (granulation temperature and drying vacuum) were recorded as ranges rather than actual observed values during commercial manufacturing.",
            preventiveControl = "Update BMR fields to require exact numerical entries with calibrated instrument IDs and supervisor sign-off at each critical step."
        ),
        Fda483RecordEntity(
            obsNumber = "483-008",
            year = 2023,
            company = "Zenith Steriles",
            category = "Data Integrity",
            title = "Shared System Credentials",
            citation = "21 CFR Part 11 / EU Annex 11",
            summary = "Multiple QC analysts shared a single administrator login on UV-Vis spectrophotometers and could delete or overwrite raw spectral files.",
            preventiveControl = "Disable shared logins, enforce role-based access control separating analysts from IT admins, and back up raw data automatically to write-once storage."
        ),
        Fda483RecordEntity(
            obsNumber = "483-009",
            year = 2023,
            company = "Orion APIs",
            category = "Validation",
            title = "Computerized System Validation",
            citation = "21 CFR 211.68 / GAMP 5",
            summary = "Spreadsheet templates used for potency and assay calculations were neither locked against formula edits nor validated for boundary inputs.",
            preventiveControl = "Validate all GxP spreadsheets (IQ/OQ/PQ), password-protect formulas, and store master templates in a controlled repository."
        ),
        Fda483RecordEntity(
            obsNumber = "483-010",
            year = 2022,
            company = "Aegis Injectables",
            category = "Deviations",
            title = "Environmental Monitoring Excursion",
            citation = "21 CFR 211.42 / EU Annex 1",
            summary = "Grade A/B viable particle excursions during aseptic filling were not evaluated for impact on product sterility prior to lot disposition.",
            preventiveControl = "Link environmental monitoring alerts directly to batch disposition holds and perform microorganism identification on every Grade A/B recovery."
        )
    )
}
