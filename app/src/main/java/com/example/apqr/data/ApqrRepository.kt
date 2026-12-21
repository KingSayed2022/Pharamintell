package com.example.apqr.data

import android.content.Context
import com.example.apqr.domain.ApqrDataset
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class ApqrRepository(context: Context) {
    private val workspaceFile = File(context.filesDir, "pharmaqlines_apqr_workspace.json")
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val adapter = moshi.adapter(ApqrDataset::class.java)

    suspend fun loadWorkspace(): ApqrDataset = withContext(Dispatchers.IO) {
        if (!workspaceFile.exists()) {
            val sample = SampleDatasetFactory.createSampleAtorvastatinApqr()
            saveWorkspace(sample)
            return@withContext sample
        }
        runCatching { adapter.fromJson(workspaceFile.readText(Charsets.UTF_8)) }.getOrNull()
            ?: SampleDatasetFactory.createSampleAtorvastatinApqr()
    }

    suspend fun saveWorkspace(dataset: ApqrDataset) = withContext(Dispatchers.IO) {
        val tmp = File(workspaceFile.parentFile, "${workspaceFile.name}.tmp")
        tmp.writeText(adapter.toJson(dataset), Charsets.UTF_8)
        tmp.renameTo(workspaceFile)
    }

    suspend fun resetToSample(): ApqrDataset = withContext(Dispatchers.IO) {
        val sample = SampleDatasetFactory.createSampleAtorvastatinApqr()
        saveWorkspace(sample)
        sample
    }

    companion object {
        fun utcNowLabel(): String = SimpleDateFormat("yyyy-MM-dd HH:mm 'UTC'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())
    }
}
