package com.example.apqr.domain

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sqrt

data class EvaluatedPoint(
    val measurement: BatchMeasurement,
    val numericValue: Double?,
    val movingRange: Double?,
    val isCensored: Boolean,
    val isOos: Boolean,
    val ootRules: List<String>
)

data class SpcSummary(
    val parameter: ParameterSpec,
    val totalRows: Int,
    val n: Int,
    val censoredCount: Int,
    val oosCount: Int,
    val ootCount: Int,
    val mean: Double,
    val median: Double,
    val min: Double,
    val max: Double,
    val range: Double,
    val stdDevOverall: Double,
    val stdDevWithin: Double,
    val cp: Double?,
    val cpu: Double?,
    val cpl: Double?,
    val cpk: Double?,
    val pp: Double?,
    val ppu: Double?,
    val ppl: Double?,
    val ppk: Double?,
    val sigmaLevel: Double?,
    val expectedPpmOos: Double?,
    val skewness: Double,
    val excessKurtosis: Double,
    val normalityPValue: Double,
    val isNormal: Boolean,
    val iUcl: Double,
    val iLcl: Double,
    val iUpper2S: Double,
    val iLower2S: Double,
    val mrMean: Double,
    val mrUcl: Double,
    val verdict: CapabilityVerdict,
    val points: List<EvaluatedPoint>
)

data class StabilityRegressionResult(
    val condition: String,
    val parameterName: String,
    val unit: String,
    val n: Int,
    val slopePerMonth: Double,
    val intercept: Double,
    val rSquared: Double,
    val lsl: Double?,
    val usl: Double?,
    val projectedShelfLifeMonths: Double?,
    val batchSeries: Map<String, List<StabilityPoint>>,
    val maxTimepoint: Int
)

object SpcEngine {
    private const val D2_N2 = 1.128
    private const val IMR_SIGMA_FACTOR = 2.66
    private const val D4_N2 = 3.267

    fun parseNumericValue(raw: String, spec: ParameterSpec): Pair<Double?, Boolean> {
        val cleaned = raw.trim().uppercase()
        if (cleaned.isEmpty() || cleaned == "NT" || cleaned == "N/T" || cleaned == "NA" || cleaned == "N/A" || cleaned == "-") {
            return null to false
        }
        val isCensoredToken = cleaned == "ND" || cleaned == "BDL" || cleaned == "BLQ" ||
            cleaned.startsWith("<LOQ") || cleaned.startsWith("<") || cleaned.contains("NOT DETECT")
        if (isCensoredToken) {
            val inlineLimit = cleaned.replace("<", "").replace("LOQ", "").trim().toDoubleOrNull()
            val loq = inlineLimit ?: spec.loq ?: 0.0
            val substituted = when (spec.censoredRule) {
                CensoredRule.USE_LOQ -> loq
                CensoredRule.USE_HALF_LOQ -> loq / 2.0
                CensoredRule.EXCLUDE -> return null to true
            }
            return substituted to true
        }
        val stripped = cleaned.replace("%", "").replace(",", "").trim()
        return stripped.toDoubleOrNull() to false
    }

    fun evaluate(parameter: ParameterSpec, rawMeasurements: List<BatchMeasurement>): SpcSummary {
        val ordered = rawMeasurements.sortedBy { it.batchDate + "_" + it.batchNo }
        val parsedPairs = ordered.map { m -> m to parseNumericValue(m.rawValue, parameter) }
        val numericValues = parsedPairs.mapNotNull { it.second.first }
        val censoredCount = parsedPairs.count { it.second.second }

        if (numericValues.isEmpty()) {
            return SpcSummary(
                parameter = parameter, totalRows = ordered.size, n = 0, censoredCount = censoredCount,
                oosCount = 0, ootCount = 0, mean = 0.0, median = 0.0, min = 0.0, max = 0.0, range = 0.0,
                stdDevOverall = 0.0, stdDevWithin = 0.0,
                cp = null, cpu = null, cpl = null, cpk = null, pp = null, ppu = null, ppl = null, ppk = null,
                sigmaLevel = null, expectedPpmOos = null, skewness = 0.0, excessKurtosis = 0.0,
                normalityPValue = 1.0, isNormal = true,
                iUcl = 0.0, iLcl = 0.0, iUpper2S = 0.0, iLower2S = 0.0, mrMean = 0.0, mrUcl = 0.0,
                verdict = CapabilityVerdict.INSUFFICIENT_DATA,
                points = parsedPairs.map { (m, pv) -> EvaluatedPoint(m, pv.first, null, pv.second, false, emptyList()) }
            )
        }

        val n = numericValues.size
        val mean = numericValues.average()
        val sortedVals = numericValues.sorted()
        val median = if (n % 2 == 1) sortedVals[n / 2] else (sortedVals[n / 2 - 1] + sortedVals[n / 2]) / 2.0
        val minVal = sortedVals.first()
        val maxVal = sortedVals.last()
        val varianceOverall = if (n > 1) numericValues.sumOf { (it - mean).pow(2) } / (n - 1) else 0.0
        val sdOverall = sqrt(varianceOverall)

        val mrValues = mutableListOf<Double>()
        for (i in 1 until numericValues.size) mrValues.add(abs(numericValues[i] - numericValues[i - 1]))
        val mrMean = if (mrValues.isNotEmpty()) mrValues.average() else 0.0
        val sdWithin = if (mrMean > 0.0) mrMean / D2_N2 else sdOverall

        val iUcl = mean + IMR_SIGMA_FACTOR * mrMean
        val iLcl = mean - IMR_SIGMA_FACTOR * mrMean
        val sigmaCtrl = if (mrMean > 0.0) mrMean / D2_N2 else sdOverall
        val iUpper2S = mean + 2.0 * sigmaCtrl
        val iLower2S = mean - 2.0 * sigmaCtrl
        val mrUcl = D4_N2 * mrMean

        val lsl = parameter.lsl
        val usl = parameter.usl
        val validWithin = sdWithin > 1e-12
        val validOverall = sdOverall > 1e-12

        val cp = if (parameter.specType == SpecType.TWO_SIDED && lsl != null && usl != null && validWithin) (usl - lsl) / (6.0 * sdWithin) else null
        val cpu = if ((parameter.specType == SpecType.TWO_SIDED || parameter.specType == SpecType.UPPER_ONLY_NMT) && usl != null && validWithin) (usl - mean) / (3.0 * sdWithin) else null
        val cpl = if ((parameter.specType == SpecType.TWO_SIDED || parameter.specType == SpecType.LOWER_ONLY_NLT) && lsl != null && validWithin) (mean - lsl) / (3.0 * sdWithin) else null
        val cpk = when (parameter.specType) {
            SpecType.TWO_SIDED -> if (cpu != null && cpl != null) minOf(cpu, cpl) else null
            SpecType.UPPER_ONLY_NMT -> cpu
            SpecType.LOWER_ONLY_NLT -> cpl
            SpecType.INFORMATIONAL -> null
        }

        val pp = if (parameter.specType == SpecType.TWO_SIDED && lsl != null && usl != null && validOverall) (usl - lsl) / (6.0 * sdOverall) else null
        val ppu = if ((parameter.specType == SpecType.TWO_SIDED || parameter.specType == SpecType.UPPER_ONLY_NMT) && usl != null && validOverall) (usl - mean) / (3.0 * sdOverall) else null
        val ppl = if ((parameter.specType == SpecType.TWO_SIDED || parameter.specType == SpecType.LOWER_ONLY_NLT) && lsl != null && validOverall) (mean - lsl) / (3.0 * sdOverall) else null
        val ppk = when (parameter.specType) {
            SpecType.TWO_SIDED -> if (ppu != null && ppl != null) minOf(ppu, ppl) else null
            SpecType.UPPER_ONLY_NMT -> ppu
            SpecType.LOWER_ONLY_NLT -> ppl
            SpecType.INFORMATIONAL -> null
        }

        val sigmaLevel = cpk?.let { it * 3.0 }
        val expectedPpm = if (validOverall && parameter.specType != SpecType.INFORMATIONAL) {
            val upperTail = if (usl != null && parameter.specType != SpecType.LOWER_ONLY_NLT) 1.0 - normalCdf((usl - mean) / sdOverall) else 0.0
            val lowerTail = if (lsl != null && parameter.specType != SpecType.UPPER_ONLY_NMT) normalCdf((lsl - mean) / sdOverall) else 0.0
            ((upperTail + lowerTail) * 1_000_000.0).coerceAtLeast(0.0)
        } else null

        val skewness = if (n >= 3 && validOverall) numericValues.sumOf { ((it - mean) / sdOverall).pow(3) } / n else 0.0
        val excessKurtosis = if (n >= 4 && validOverall) (numericValues.sumOf { ((it - mean) / sdOverall).pow(4) } / n) - 3.0 else 0.0
        val jb = if (n >= 6) (n / 6.0) * (skewness.pow(2) + (excessKurtosis.pow(2) / 4.0)) else 0.0
        val normalityP = exp(-jb / 2.0).coerceIn(0.0001, 1.0)
        val isNormal = n < 8 || normalityP >= 0.05

        val ruleFlagsByIdx = Array(parsedPairs.size) { mutableListOf<String>() }
        var prevNumeric: Double? = null
        var sideStreak = 0
        var lastSide = 0
        var trendStreak = 1
        var lastDir = 0

        val evalPoints = parsedPairs.mapIndexed { idx, (m, pv) ->
            val v = pv.first
            val mr = if (v != null && prevNumeric != null) abs(v - prevNumeric!!) else null
            val oos = v != null && (
                (usl != null && parameter.specType != SpecType.LOWER_ONLY_NLT && v > usl) ||
                    (lsl != null && parameter.specType != SpecType.UPPER_ONLY_NMT && v < lsl)
                )
            if (v != null && n >= 4) {
                if (sigmaCtrl > 1e-12 && (v > iUcl || v < iLcl)) ruleFlagsByIdx[idx].add("Rule 1: >3σ")
                val side = when { v > mean -> 1; v < mean -> -1; else -> 0 }
                if (side != 0 && side == lastSide) sideStreak++ else { sideStreak = if (side != 0) 1 else 0; lastSide = side }
                if (sideStreak >= 7) ruleFlagsByIdx[idx].add("Rule 2: 7+ same side")
                val prev = prevNumeric
                if (prev != null) {
                    val dir = when { v > prev -> 1; v < prev -> -1; else -> 0 }
                    if (dir != 0 && dir == lastDir) trendStreak++ else { trendStreak = if (dir != 0) 2 else 1; lastDir = dir }
                    if (trendStreak >= 6) ruleFlagsByIdx[idx].add("Rule 3: 6-pt trend")
                }
                prevNumeric = v
            }
            EvaluatedPoint(m, v, mr, pv.second, oos, ruleFlagsByIdx[idx].toList())
        }

        val verdict = when {
            parameter.specType == SpecType.INFORMATIONAL -> CapabilityVerdict.INFORMATIONAL
            n < 4 || cpk == null -> CapabilityVerdict.INSUFFICIENT_DATA
            cpk >= 1.67 -> CapabilityVerdict.HIGHLY_CAPABLE
            cpk >= parameter.capableThreshold -> CapabilityVerdict.CAPABLE
            cpk >= 1.00 -> CapabilityVerdict.MARGINAL
            else -> CapabilityVerdict.NOT_CAPABLE
        }

        return SpcSummary(
            parameter, ordered.size, n, censoredCount,
            evalPoints.count { it.isOos }, evalPoints.count { it.ootRules.isNotEmpty() },
            mean, median, minVal, maxVal, maxVal - minVal, sdOverall, sdWithin,
            cp, cpu, cpl, cpk, pp, ppu, ppl, ppk, sigmaLevel, expectedPpm,
            skewness, excessKurtosis, normalityP, isNormal,
            iUcl, iLcl, iUpper2S, iLower2S, mrMean, mrUcl, verdict, evalPoints
        )
    }

    fun evaluateStability(condition: String, parameterName: String, allPoints: List<StabilityPoint>): StabilityRegressionResult? {
        val filtered = allPoints.filter { it.condition == condition && it.parameterName == parameterName }
        if (filtered.isEmpty()) return null
        val xs = filtered.map { it.timepointMonths.toDouble() }
        val ys = filtered.map { it.value }
        val xMean = xs.average()
        val yMean = ys.average()
        val sxx = xs.sumOf { (it - xMean).pow(2) }
        val sxy = xs.zip(ys).sumOf { (x, y) -> (x - xMean) * (y - yMean) }
        val slope = if (sxx > 1e-12) sxy / sxx else 0.0
        val intercept = yMean - slope * xMean
        val sst = ys.sumOf { (it - yMean).pow(2) }
        val sse = xs.zip(ys).sumOf { (x, y) -> (y - (intercept + slope * x)).pow(2) }
        val r2 = if (sst > 1e-12) (1.0 - sse / sst).coerceIn(0.0, 1.0) else 1.0
        val lsl = filtered.firstOrNull { it.lsl != null }?.lsl
        val usl = filtered.firstOrNull { it.usl != null }?.usl
        val projectedMonths = when {
            slope < -1e-6 && lsl != null -> ((lsl - intercept) / slope).takeIf { it > 0.0 && it < 120.0 }
            slope > 1e-6 && usl != null -> ((usl - intercept) / slope).takeIf { it > 0.0 && it < 120.0 }
            else -> null
        }
        return StabilityRegressionResult(
            condition, parameterName, filtered.first().unit, filtered.size, slope, intercept, r2, lsl, usl, projectedMonths,
            filtered.groupBy { it.batchNo }.mapValues { (_, list) -> list.sortedBy { it.timepointMonths } },
            filtered.maxOf { it.timepointMonths }
        )
    }

    private fun normalCdf(z: Double): Double {
        val sign = if (z < 0.0) -1.0 else 1.0
        val x = abs(z) / sqrt(2.0)
        val t = 1.0 / (1.0 + 0.3275911 * x)
        val erf = 1.0 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * exp(-x * x)
        return 0.5 * (1.0 + sign * erf)
    }
}
