package com.example.apqr.data

import com.example.apqr.domain.ApqrDataset
import com.example.apqr.domain.AuditEntry
import com.example.apqr.domain.BatchMeasurement
import com.example.apqr.domain.CensoredRule
import com.example.apqr.domain.ImportRecord
import com.example.apqr.domain.ParameterCategory
import com.example.apqr.domain.ParameterSpec
import com.example.apqr.domain.ProcessStage
import com.example.apqr.domain.QmsEvent
import com.example.apqr.domain.QmsEventType
import com.example.apqr.domain.QmsSeverity
import com.example.apqr.domain.SpecType
import com.example.apqr.domain.StabilityPoint
import com.example.apqr.domain.StageType

object SampleDatasetFactory {
    fun createSampleAtorvastatinApqr(): ApqrDataset {
        val ksmStage = ProcessStage("stage_ksm", StageType.KSM, 1, "KSM: ATS-M4 Ester", "KSM-01", "ChemSource Global / Vendor-A & B")
        val kiStage = ProcessStage("stage_ki", StageType.KI, 2, "KI: ATS-M5 Hydroxy Ester", "KI-01", "Synthesis Block B")
        val ipcStage = ProcessStage("stage_ipc", StageType.IPC, 3, "IPC: Hydrolysis Check", "IPC-01", "IPQC Lab / Block B")
        val int1Stage = ProcessStage("stage_int1", StageType.INTERMEDIATE, 4, "Intermediate Stage I (Crude)", "INT-01", "Production Train A")
        val int2Stage = ProcessStage("stage_int2", StageType.INTERMEDIATE, 5, "Intermediate Stage II (Purified)", "INT-02", "Production Train A")
        val apiStage = ProcessStage("stage_api", StageType.API, 6, "API Stage: Atorvastatin Calcium", "API-01", "Cleanroom Unit-II / QC Release")
        val stages = listOf(ksmStage, kiStage, ipcStage, int1Stage, int2Stage, apiStage)

        val params = listOf(
            ParameterSpec("p_ksm_purity", ksmStage.id, ParameterCategory.ANALYTICAL_CQA, "KSM HPLC Purity", "% w/w", SpecType.LOWER_ONLY_NLT, lsl = 98.5, target = 99.4),
            ParameterSpec("p_ksm_moisture", ksmStage.id, ParameterCategory.ANALYTICAL_CQA, "KSM Water Content (KF)", "% w/w", SpecType.UPPER_ONLY_NMT, usl = 0.50, target = 0.22),
            ParameterSpec("p_ki_assay", kiStage.id, ParameterCategory.ANALYTICAL_CQA, "KI Assay (HPLC)", "% w/w", SpecType.TWO_SIDED, lsl = 97.5, target = 99.1, usl = 101.5),
            ParameterSpec("p_ki_temp", kiStage.id, ParameterCategory.MANUFACTURING_CPP, "Reaction Temperature", "°C", SpecType.TWO_SIDED, lsl = 20.0, target = 25.0, usl = 30.0),
            ParameterSpec("p_ki_yield", kiStage.id, ParameterCategory.YIELD, "KI Stage Yield", "%", SpecType.TWO_SIDED, lsl = 82.0, target = 89.0, usl = 95.0),
            ParameterSpec("p_ipc_conv", ipcStage.id, ParameterCategory.ANALYTICAL_CQA, "Reaction Conversion", "%", SpecType.LOWER_ONLY_NLT, lsl = 99.0, target = 99.7),
            ParameterSpec("p_ipc_ph", ipcStage.id, ParameterCategory.MANUFACTURING_CPP, "Neutralization pH", "pH", SpecType.TWO_SIDED, lsl = 6.8, target = 7.2, usl = 7.6),
            ParameterSpec("p_int1_purity", int1Stage.id, ParameterCategory.ANALYTICAL_CQA, "Crude Purity (HPLC)", "%", SpecType.LOWER_ONLY_NLT, lsl = 96.5, target = 98.4),
            ParameterSpec("p_int1_reflux", int1Stage.id, ParameterCategory.MANUFACTURING_CPP, "Reflux Hold Time", "hrs", SpecType.TWO_SIDED, lsl = 3.5, target = 4.0, usl = 4.5),
            ParameterSpec("p_int1_yield", int1Stage.id, ParameterCategory.YIELD, "Stage I Yield", "%", SpecType.TWO_SIDED, lsl = 80.0, target = 87.5, usl = 94.0),
            ParameterSpec("p_int2_purity", int2Stage.id, ParameterCategory.ANALYTICAL_CQA, "Purified Purity", "%", SpecType.LOWER_ONLY_NLT, lsl = 98.8, target = 99.5),
            ParameterSpec("p_int2_dry_temp", int2Stage.id, ParameterCategory.MANUFACTURING_CPP, "Vacuum Drying Temp", "°C", SpecType.TWO_SIDED, lsl = 50.0, target = 55.0, usl = 60.0),
            ParameterSpec("p_int2_yield", int2Stage.id, ParameterCategory.YIELD, "Stage II Yield", "%", SpecType.TWO_SIDED, lsl = 84.0, target = 91.0, usl = 97.0),
            ParameterSpec("p_api_assay", apiStage.id, ParameterCategory.ANALYTICAL_CQA, "API Assay (Anhydrous)", "% w/w", SpecType.TWO_SIDED, lsl = 98.0, target = 100.0, usl = 102.0),
            ParameterSpec("p_api_imp_a", apiStage.id, ParameterCategory.ANALYTICAL_CQA, "Desfluoro Impurity A", "% w/w", SpecType.UPPER_ONLY_NMT, usl = 0.15, target = 0.04, loq = 0.02, censoredRule = CensoredRule.USE_HALF_LOQ),
            ParameterSpec("p_api_lod", apiStage.id, ParameterCategory.ANALYTICAL_CQA, "Water Content (LOD)", "% w/w", SpecType.UPPER_ONLY_NMT, usl = 5.0, target = 3.9),
            ParameterSpec("p_api_eth", apiStage.id, ParameterCategory.ANALYTICAL_CQA, "Residual Ethanol (GC)", "ppm", SpecType.UPPER_ONLY_NMT, usl = 5000.0, target = 1800.0),
            ParameterSpec("p_api_yield", apiStage.id, ParameterCategory.YIELD, "Overall API Stage Yield", "%", SpecType.TWO_SIDED, lsl = 85.0, target = 91.5, usl = 97.0)
        )

        val dates = listOf(
            "2026-01-12", "2026-01-28", "2026-02-14", "2026-03-03", "2026-03-21",
            "2026-04-10", "2026-04-29", "2026-05-16", "2026-06-05", "2026-06-24",
            "2026-07-14", "2026-08-02", "2026-08-22", "2026-09-10", "2026-09-29",
            "2026-10-18", "2026-11-05", "2026-11-23"
        )
        val measurements = mutableListOf<BatchMeasurement>()
        fun addSeries(stageId: String, paramId: String, prefix: String, values: List<String>, sheet: String, equipFn: (Int) -> String = { if (it % 2 == 0) "Train A" else "Train B" }) {
            values.forEachIndexed { idx, v ->
                measurements.add(BatchMeasurement(stageId = stageId, parameterId = paramId, batchNo = "$prefix-${2601 + idx}", batchDate = dates[idx % dates.size], rawValue = v, equipmentOrSupplier = equipFn(idx), sourceRef = "$sheet!D${idx + 5}"))
            }
        }

        addSeries(ksmStage.id, "p_ksm_purity", "KSM", listOf("99.4","99.3","99.5","99.2","99.4","99.6","99.1","99.3","99.5","99.4","99.2","99.3","99.4","99.5","99.1","99.3","99.4","99.5"), "KSM_Data") { if (it < 10) "Vendor-A" else "Vendor-B" }
        addSeries(ksmStage.id, "p_ksm_moisture", "KSM", listOf("0.18","0.21","0.19","0.25","0.22","0.20","0.27","0.23","0.21","0.19","0.24","0.26","0.22","0.20","0.23","0.19","0.21","0.22"), "KSM_Data") { if (it < 10) "Vendor-A" else "Vendor-B" }
        addSeries(kiStage.id, "p_ki_assay", "KI", listOf("99.1","98.9","99.3","99.0","99.2","99.4","98.8","99.1","99.0","99.3","99.2","98.9","99.1","99.4","99.0","99.2","99.3","99.1"), "KI_Data")
        addSeries(kiStage.id, "p_ki_temp", "KI", listOf("24.8","25.1","25.4","24.9","25.2","24.6","25.5","25.0","24.7","25.3","25.1","24.8","25.6","25.2","24.9","25.0","25.3","25.1"), "KI_CPP")
        addSeries(kiStage.id, "p_ki_yield", "KI", listOf("88.4","89.2","87.9","88.8","89.6","90.1","88.2","89.0","88.7","89.4","88.1","87.6","89.3","89.8","88.5","89.1","89.4","88.9"), "KI_CPP")
        addSeries(ipcStage.id, "p_ipc_conv", "IPC", listOf("99.6","99.7","99.5","99.8","99.6","99.7","99.6","99.8","99.5","99.7","99.6","99.7","99.8","99.6","99.7","99.5","99.8","99.7"), "IPC_Checks")
        addSeries(ipcStage.id, "p_ipc_ph", "IPC", listOf("7.18","7.22","7.20","7.15","7.24","7.19","7.25","7.21","7.17","7.23","7.20","7.16","7.22","7.24","7.19","7.21","7.18","7.22"), "IPC_Checks")
        addSeries(int1Stage.id, "p_int1_purity", "INT1", listOf("98.2","98.5","98.3","98.1","98.4","98.6","98.2","98.4","98.3","98.5","98.0","98.3","98.4","98.7","98.2","98.5","98.3","98.6"), "Int_Stage1")
        addSeries(int1Stage.id, "p_int1_reflux", "INT1", listOf("4.0","4.1","3.9","4.0","4.2","4.0","3.9","4.1","4.0","3.9","4.1","4.0","4.2","4.0","3.9","4.0","4.1","4.0"), "Int_Stage1")
        addSeries(int1Stage.id, "p_int1_yield", "INT1", listOf("86.8","87.5","88.1","86.4","87.9","88.3","87.1","86.9","87.8","88.0","86.2","87.4","87.6","88.2","87.0","87.7","88.1","87.5"), "Int_Stage1")
        addSeries(int2Stage.id, "p_int2_purity", "INT2", listOf("99.4","99.5","99.6","99.3","99.5","99.6","99.4","99.5","99.4","99.7","99.5","99.3","99.6","99.5","99.4","99.5","99.6","99.4"), "Int_Stage2")
        addSeries(int2Stage.id, "p_int2_dry_temp", "INT2", listOf("54.2","56.8","53.9","57.1","55.0","58.2","54.4","56.5","53.1","57.9","55.6","58.4","54.8","57.2","53.6","58.1","56.9","57.5"), "Int_Stage2")
        addSeries(int2Stage.id, "p_int2_yield", "INT2", listOf("90.5","91.2","90.8","91.4","90.1","91.8","90.9","91.0","90.6","91.5","89.9","91.1","91.3","91.6","90.7","91.2","91.4","91.0"), "Int_Stage2")
        addSeries(apiStage.id, "p_api_assay", "ATV", listOf("99.8","100.1","99.9","99.7","100.2","100.0","99.6","99.9","100.3","100.1","99.8","99.9","100.0","100.2","99.7","99.9","100.1","100.0"), "API_Release")
        addSeries(apiStage.id, "p_api_imp_a", "ATV", listOf("0.03","<LOQ","0.04","0.03","0.05","0.03","0.04","0.06","0.03","0.04","0.09","0.05","0.04","0.03","0.05","0.04","0.03","0.04"), "API_Release")
        addSeries(apiStage.id, "p_api_lod", "ATV", listOf("3.8","3.9","4.1","3.7","3.9","4.0","3.8","4.2","3.9","4.0","3.8","4.1","3.9","3.7","4.0","3.9","4.1","3.8"), "API_Release")
        addSeries(apiStage.id, "p_api_eth", "ATV", listOf("1650","1720","1690","1760","1710","1800","1780","1820","1890","1950","2040","2160","2290","2410","2520","2680","2590","2480"), "API_Release")
        addSeries(apiStage.id, "p_api_yield", "ATV", listOf("91.2","91.8","90.9","91.5","92.1","91.4","90.7","91.6","91.9","91.3","91.0","91.7","92.0","91.5","91.1","91.8","91.4","91.6"), "API_Release")

        val qmsEvents = listOf(
            QmsEvent("q1", "CC-2026-014", QmsEventType.CHANGE_CONTROL, "KSM: ATS-M4 Ester", "KSM-2611+", QmsSeverity.MAJOR, "Supplier Change", "Qualified alternate Vendor-B for KSM ATS-M4 Ester to improve supply continuity.", "Closed", "2026-05-12", "2026-07-08"),
            QmsEvent("q2", "CC-2026-029", QmsEventType.CHANGE_CONTROL, "Intermediate Stage II", "INT2-2614+", QmsSeverity.MINOR, "Equipment Upgrade", "Upgraded vacuum tray dryer PID controller sensor calibration interval.", "Open", "2026-10-03", ""),
            QmsEvent("q3", "OOT-2026-006", QmsEventType.OOT, "API Stage", "ATV-2612..2616", QmsSeverity.MAJOR, "Process Drift", "Upward trend observed in Residual Ethanol (GC) from 1890 to 2680 ppm (within 5000 ppm limit).", "Under Investigation", "2026-10-20", ""),
            QmsEvent("q4", "OOS-2026-002", QmsEventType.OOS, "Intermediate Stage I", "INT1-2611", QmsSeverity.CRITICAL, "Lab Error", "Initial HPLC assay sample prep dilution error (Phase I lab investigation; retest passed 98.0%).", "Closed", "2026-08-03", "2026-08-19"),
            QmsEvent("q5", "DEV-2026-008", QmsEventType.DEVIATION, "Intermediate Stage II", "INT2-2606", QmsSeverity.MAJOR, "Equipment Drift", "Vacuum drying temperature spiked briefly to 58.2°C (limit 60°C) due to chilled water swing.", "Closed", "2026-04-11", "2026-04-28"),
            QmsEvent("q6", "DEV-2026-011", QmsEventType.DEVIATION, "Intermediate Stage II", "INT2-2612", QmsSeverity.MINOR, "Equipment Drift", "Drying cycle heater relay chattered causing +1.4°C overshoot for 18 min.", "Closed", "2026-08-04", "2026-08-22"),
            QmsEvent("q7", "DEV-2026-015", QmsEventType.DEVIATION, "API Stage", "ATV-2615", QmsSeverity.MINOR, "Human Error", "Minor delay (22 min) logging drying vacuum pressure in eBMR.", "Closed", "2026-09-30", "2026-10-12"),
            QmsEvent("q8", "DEV-2026-019", QmsEventType.DEVIATION, "KI Stage", "KI-2613", QmsSeverity.MINOR, "Raw Material", "Minor viscosity variation noted in lot charge; reaction completed normally.", "Closed", "2026-09-11", "2026-09-25"),
            QmsEvent("q9", "CAPA-2026-005", QmsEventType.CAPA, "Intermediate Stage II", "All INT2", QmsSeverity.MAJOR, "Equipment Drift", "Replace tray dryer thermostat relays and tighten preventive maintenance to quarterly.", "Open", "2026-08-25", ""),
            QmsEvent("q10", "CAPA-2026-009", QmsEventType.CAPA, "API Stage", "ATV-2616+", QmsSeverity.MAJOR, "Process Drift", "Inspect vacuum condenser chiller coil fouling and restore drying end-point check.", "Open", "2026-10-25", "")
        )

        val stabilityPoints = mutableListOf<StabilityPoint>()
        val tps = listOf(0, 3, 6, 9, 12, 18, 24)
        mapOf("ATV-2504" to listOf(100.1,99.9,99.8,99.7,99.6,99.4,99.3), "ATV-2511" to listOf(99.9,99.8,99.7,99.5,99.4,99.3,99.1), "ATV-2601" to listOf(100.0,99.9,99.8,99.6,99.5)).forEach { (b, vals) ->
            vals.forEachIndexed { i, v -> stabilityPoints.add(StabilityPoint(batchNo = b, condition = "25°C / 60% RH", packType = "Triple-laminated Foil / HDPE", parameterName = "API Assay", unit = "% w/w", timepointMonths = tps[i], value = v, lsl = 98.0, usl = 102.0)) }
        }
        mapOf("ATV-2504" to listOf(0.03,0.04,0.04,0.05,0.06,0.07,0.08), "ATV-2511" to listOf(0.04,0.04,0.05,0.06,0.07,0.08,0.09), "ATV-2601" to listOf(0.03,0.04,0.05,0.05,0.06)).forEach { (b, vals) ->
            vals.forEachIndexed { i, v -> stabilityPoints.add(StabilityPoint(batchNo = b, condition = "25°C / 60% RH", packType = "Triple-laminated Foil / HDPE", parameterName = "Desfluoro Impurity A", unit = "% w/w", timepointMonths = tps[i], value = v, usl = 0.15)) }
        }
        mapOf("ATV-2504" to listOf(100.1,99.6,99.1), "ATV-2511" to listOf(99.9,99.5,98.9), "ATV-2601" to listOf(100.0,99.6,99.2)).forEach { (b, vals) ->
            vals.forEachIndexed { i, v -> stabilityPoints.add(StabilityPoint(batchNo = b, condition = "40°C / 75% RH", packType = "Triple-laminated Foil / HDPE", parameterName = "API Assay", unit = "% w/w", timepointMonths = listOf(0,3,6)[i], value = v, lsl = 98.0, usl = 102.0)) }
        }
        mapOf("ATV-2504" to listOf(100.1,99.8,99.6,99.4,99.2), "ATV-2511" to listOf(99.9,99.7,99.4,99.3,99.0)).forEach { (b, vals) ->
            vals.forEachIndexed { i, v -> stabilityPoints.add(StabilityPoint(batchNo = b, condition = "30°C / 65% RH", packType = "Triple-laminated Foil / HDPE", parameterName = "API Assay", unit = "% w/w", timepointMonths = tps[i], value = v, lsl = 98.0, usl = 102.0)) }
        }

        return ApqrDataset(
            isSampleData = true,
            stages = stages,
            parameters = params,
            measurements = measurements,
            qmsEvents = qmsEvents,
            stabilityPoints = stabilityPoints,
            imports = listOf(ImportRecord("imp1", "ATV_2026_KSM_KI_API_MasterData.xlsx", "2026-12-01 09:42 UTC", measurements.size, "9f2a8c1e7b44d01e33b2f6c8a0e19d74", "Verified")),
            auditLogs = listOf(
                AuditEntry("a1", "2026-12-01 09:42 UTC", "QA Specialist", "EXCEL_IMPORT", "Atorvastatin Calcium API", "Imported ${measurements.size} measurements across 6 stages.", "Initial APQR 2026 workbook ingestion", "9f2a8c1e...d74"),
                AuditEntry("a2", "2026-12-04 14:15 UTC", "QC Reviewer", "SPEC_VERIFY", "Desfluoro Impurity A", "Confirmed censored data rule: Substitute LOQ/2 (0.01% w/w) for <LOQ observations.", "SOP-QC-042 statistical protocol alignment", "4b7c210e...19a")
            )
        )
    }
}
